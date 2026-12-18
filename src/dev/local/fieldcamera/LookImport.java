package dev.local.fieldcamera;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.OpenableColumns;
import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

final class LookImport {
    final String id, name;
    final Cube table;
    private LookImport(String id,String name,Cube table){this.id=id;this.name=name;this.table=table;}

    static Uri attachment(Intent intent){
        Uri uri=intent.getData();
        if(uri==null || Intent.ACTION_SEND.equals(intent.getAction())){
            Object stream=intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if(stream instanceof Uri)uri=(Uri)stream;
        }
        if(uri!=null)return uri;
        ClipData clip=intent.getClipData();
        if(clip!=null)for(int i=0;i<clip.getItemCount();i++){
            uri=clip.getItemAt(i).getUri();
            if(uri!=null)return uri;
        }
        return null;
    }

    private static String basename(String text){
        if(text==null)return "";
        int slash=Math.max(text.lastIndexOf('/'),text.lastIndexOf('\\'));
        return text.substring(slash+1).trim();
    }
    private static boolean lookName(String name){
        String lower=name.toLowerCase(Locale.ROOT);return lower.endsWith(".cube") || lower.endsWith(".xmp");
    }

    private static String displayName(Context ctx,Uri uri,boolean external) throws IOException {
        String pathName=basename(uri.getLastPathSegment()), name="";
        if("content".equals(uri.getScheme()))try(Cursor c=ctx.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null && c.moveToFirst() && c.getColumnIndex(OpenableColumns.DISPLAY_NAME)>=0)
                name=basename(c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)));
        }catch(RuntimeException ignored){/* Opening the stream is the authoritative read check. */}
        // MediaStore can append its MIME extension when the sender labels an XMP as RDF.
        if(name.toLowerCase(Locale.ROOT).endsWith(".xmp.rdf"))name=name.substring(0,name.length()-4);
        if(!lookName(name) && lookName(pathName))name=pathName;
        if(name.isEmpty() && pathName.contains("."))name=pathName;
        String mime="content".equals(uri.getScheme())?ctx.getContentResolver().getType(uri):null;
        boolean xmpMime="application/rdf+xml".equals(mime) || "application/x-xmp".equals(mime);
        if(external && name.contains(".") && !lookName(name) && !xmpMime)
            throw new IOException("请选择 .xmp 预设或 .cube 滤镜");
        return name.isEmpty()?"导入的 LUT":name;
    }

    private static InputStream open(Context ctx,Uri uri) throws IOException {
        if("content".equals(uri.getScheme()))return ctx.getContentResolver().openInputStream(uri);
        // Older file managers can send a readable, public file instead of a provider URI.
        String path=uri.getPath();
        if(!"file".equals(uri.getScheme()) || path==null)throw new IOException("请选择本地 .xmp 或 .cube 文件");
        File file=new File(path).getCanonicalFile();
        File shared=Environment.getExternalStorageDirectory().getCanonicalFile();
        if(!file.toPath().startsWith(shared.toPath()) || file.toPath().startsWith(new File(shared,"Android").toPath()) || !file.isFile())
            throw new IOException("无法读取此文件，请通过文件提供方重新打开");
        return new FileInputStream(file);
    }

    static LookImport copy(Context ctx,Uri uri,boolean external) throws IOException,NoSuchAlgorithmException {
        String scheme=uri.getScheme();
        if(!"content".equals(scheme) && !"file".equals(scheme))throw new IOException("请选择本地 .xmp 或 .cube 文件");
        String name=displayName(ctx,uri,external);
        File dir=new File(ctx.getFilesDir(),"looks");
        if(!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())throw new IOException("无法建立 LUT 目录");
        File temp=File.createTempFile("import-",".part",dir);
        try{
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream in=open(ctx,uri);OutputStream out=new FileOutputStream(temp)){
                if(in==null)throw new IOException("无法读取文件");
                int total=0,n;
                byte[] buffer=new byte[65536];
                while((n=in.read(buffer))!=-1){
                    total+=n;
                    if(total>Cube.MAX_BYTES)throw new IOException("文件超过 64 MB");
                    digest.update(buffer,0,n);out.write(buffer,0,n);
                }
            }
            boolean xmp=name.toLowerCase(Locale.ROOT).endsWith(".xmp");
            if(!lookName(name))try(InputStream in=new BufferedInputStream(new FileInputStream(temp))){
                int ch=in.read();if(ch==0xef && in.read()==0xbb && in.read()==0xbf)ch=in.read();
                while(ch>=0 && Character.isWhitespace(ch))ch=in.read();
                xmp=ch=='<';
            }
            if(xmp && temp.length()>XmpPreset.LIMIT)throw new IOException("XMP 预设超过 2 MB");
            if(lookName(name))name=name.substring(0,name.lastIndexOf('.')).trim();
            Cube table;
            try(InputStream in=new BufferedInputStream(new FileInputStream(temp))){
                table=xmp?XmpPreset.read(in).preview():Cube.parse(in);
            }
            StringBuilder id=new StringBuilder(69);
            for(byte b:digest.digest())id.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
            id.append(xmp?".xmp":".cube");
            File dest=new File(dir,id.toString());
            if(!dest.isFile() && !temp.renameTo(dest))throw new IOException("无法保存 LUT");
            // A repeat share of the same content must not silently undo saved edits.
            if(xmp && new File(new File(ctx.getFilesDir(),"look-edits"),id.toString()).isFile())
                table=new LookLibrary(ctx,ctx.getSharedPreferences("camera",0)).read(id.toString());
            return new LookImport(id.toString(),name,table);
        }finally{temp.delete();}
    }
}
