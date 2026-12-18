package dev.local.fieldcamera;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.text.Collator;
import java.util.Arrays;

/** Imported CUBEs are identified by content. Names and calibration swatches survive upgrades. */
final class LookLibrary {
    static final int[] REFERENCE={0xff37383a,0xff9fada0,0xffa6b9c6,0xffd8b29c,0xffe3c7bc,0xffebe7d8};
    // Shared by the proof sheet and camera so applying a just-previewed 65³ table needs no second parse.
    private static final android.util.LruCache<String,Cube> tables=new android.util.LruCache<String,Cube>(8*1024*1024){
        @Override protected int sizeOf(String id,Cube table){
            XmpRgbTable profile=table.preset==null?null:table.preset.profile;
            return 16*1024+(table.rgb==null?0:4*table.rgb.length)+(profile==null?0:profile.nodes.capacity());
        }
    };
    private static void cache(String id,Cube cube){
        if(cube.rgb==null || 4L*cube.rgb.length+16*1024<=tables.maxSize())tables.put(id,cube);
    }
    private final SharedPreferences prefs;
    private final File folder,edits,cacheDir;
    private static final Object xmpLock=new Object();

    LookLibrary(Context app,SharedPreferences prefs){
        this.prefs=prefs;folder=new File(app.getFilesDir(),"looks");
        edits=new File(app.getFilesDir(),"look-edits");cacheDir=app.getCacheDir();
    }
    String name(String id){return prefs.getString("alias."+id,prefs.getString("name."+id,id));}

    boolean edited(String id){return prefs.getBoolean("edited."+id,false);}
    long revision(String id){return prefs.getLong("revision."+id,0);}
    private File source(String id)throws IOException{
        if(!id.endsWith(".xmp") || !new File(id).getName().equals(id))throw new IOException("无效的预设");
        File original=new File(folder,id);
        if(!original.isFile())throw new FileNotFoundException("预设已移除");
        return original;
    }
    XmpPreset original(String id)throws IOException{return XmpDocument.read(source(id));}
    byte[] export(String id,XmpPreset base,XmpPreset draft)throws IOException{
        return XmpDocument.write(source(id),base,draft,name(id)+"-Edit");
    }

    // Only the private edited copy changes. Build and validate both tables before publishing anything.
    void saveEdit(String id,XmpPreset base,XmpPreset draft)throws IOException{
        File original=source(id),dest=new File(edits,id);
        boolean reset=base.same(draft);
        byte[] packet=reset?null:XmpDocument.write(original,base,draft,null);
        XmpPreset verified=reset?base:XmpPreset.read(new ByteArrayInputStream(packet));
        Cube table=verified.preview();
        RawLookCache.obtain(cacheDir,verified);
        synchronized(xmpLock){
            if(!original.isFile())throw new IOException("预设已移除");
            if(reset){
                if(dest.exists()&&!dest.delete())throw new IOException("无法还原预设");
            }else{
                if(!edits.isDirectory()&&!edits.mkdirs())throw new IOException("无法建立预设目录");
                File temp=File.createTempFile("edit-",".part",edits);
                try{
                    try(FileOutputStream out=new FileOutputStream(temp)){out.write(packet);out.getFD().sync();}
                    if(!temp.renameTo(dest))throw new IOException("保存失败，已保留上一版");
                }finally{if(temp.exists())temp.delete();}
            }
            record(id,null,table,true);
        }
    }
    void remember(String id,String original,Cube cube){record(id,original,cube,false);}
    private void record(String id,String original,Cube cube,boolean changed){
        SharedPreferences.Editor edit=prefs.edit();
        boolean refresh=changed||!prefs.contains("swatch."+id);
        if(cube.preset!=null){
            String summary=cube.preset.summary();
            if(cube.preset.profile!=null)summary="已应用 "+cube.preset.profile.edge+"³ sRGB 内嵌色表"+(summary.isEmpty()?"":"\n"+summary);
            if(!summary.equals(prefs.getString("xmpInfo."+id,null))){
                edit.putString("xmpInfo."+id,summary);refresh=true;
            }
        }
        if(original!=null)edit.putString("name."+id,original);
        if(changed)edit.putLong("revision."+id,revision(id)+1).putBoolean("edited."+id,new File(edits,id).isFile());
        if(refresh){
            int[] colors=REFERENCE.clone();cube.apply(colors,colors.length);
            StringBuilder encoded=new StringBuilder(48);
            for(int color:colors)encoded.append(Integer.toHexString(color));
            edit.putString("swatch."+id,encoded.toString()).putInt("edge."+id,cube.edge);
        }
        edit.apply();cache(id,cube);
    }

    boolean remove(String id){
        File copy=new File(folder,id);
        try{
            if(copy.exists() && !copy.delete())return false;
            if(id.endsWith(".xmp"))new File(edits,id).delete();
        }catch(SecurityException e){return false;}
        SharedPreferences.Editor edit=prefs.edit().remove("edited."+id).remove("revision."+id).remove("xmpInfo."+id).remove("alias."+id).remove("name."+id).remove("swatch."+id).remove("edge."+id);
        if(id.equals(prefs.getString("lut","")))edit.remove("lut");
        edit.apply();tables.remove(id);
        return true;
    }

    Cube read(String id)throws IOException{
        if(id.endsWith(".xmp"))synchronized(xmpLock){
            File original=source(id),edited=new File(edits,id);
            Cube parsed=tables.get(id);
            if(parsed==null){
                parsed=XmpDocument.read(edited.isFile()?edited:original).preview();
                // Older builds ignored embedded tables. Refresh the existing library entry
                // without changing its identity, edit revision, alias or source document.
                record(id,null,parsed,false);
            }
            return parsed;
        }
        File file=new File(folder,id);
        if(!file.isFile())throw new FileNotFoundException("滤镜文件已移除");
        Cube parsed=tables.get(id);
        if(parsed==null)try(InputStream in=new FileInputStream(file)){parsed=Cube.parse(in);cache(id,parsed);}
        return parsed;
    }
    File[] sorted(){
        File[] files=folder.listFiles((dir,n)->n.endsWith(".cube") || n.endsWith(".xmp"));
        if(files==null)return new File[0];
        Collator order=Collator.getInstance();
        Arrays.sort(files,(a,b)->{
            int byName=order.compare(name(a.getName()),name(b.getName()));
            return byName!=0?byName:a.getName().compareTo(b.getName());
        });
        return files;
    }
}
