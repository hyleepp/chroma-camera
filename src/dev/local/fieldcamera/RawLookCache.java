package dev.local.fieldcamera;

import android.util.LruCache;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.security.*;
import java.util.*;
import java.util.zip.CRC32;

/** Derived RAW tables, shared across lenses. Called only by the export worker. */
final class RawLookCache {
    private static final int EDGE=65, BYTES=EDGE*EDGE*EDGE*16;
    // Bump when the grade, log shaper, node layout or working space changes.
    private static final int VERSION=2;
    private static final int DISK_LIMIT=8;
    private static final LruCache<String,ByteBuffer> memory=new LruCache<>(2);

    private static String key(float[] params,float[] curves,XmpRgbTable profile)throws IOException{
        // EV lives in the per-shot 1D lookup. Grain and vignette are spatial.
        ByteBuffer data=ByteBuffer.allocate(4*(params.length+curves.length));
        data.putInt(VERSION);
        for(int i=1;i<params.length;i++)data.putFloat(params[i]);
        for(float f:curves)data.putFloat(f);
        try{
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            if(profile!=null)hash.update(profile.id.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            byte[] digest=hash.digest(data.array());
            return android.util.Base64.encodeToString(digest,android.util.Base64.NO_WRAP|android.util.Base64.URL_SAFE)+".bin";
        }catch(NoSuchAlgorithmException e){throw new IOException(e);}
    }

    static ByteBuffer obtain(File cacheRoot,XmpPreset preset)throws IOException{
        return obtain(cacheRoot,preset.parameters,preset.curves,preset.profile);
    }
    static synchronized ByteBuffer obtain(File cacheRoot,float[] params,float[] curves,XmpRgbTable profile)throws IOException{
        if(params.length!=XmpPreset.PARAM_COUNT||curves.length!=1024)throw new IOException("XMP 调色参数不完整");
        String id=key(params,curves,profile);
        ByteBuffer table=memory.get(id);
        if(table!=null)return table;
        table=ByteBuffer.allocateDirect(BYTES);
        File file=cacheRoot==null?null:new File(new File(cacheRoot,"raw-looks"),id);
        if(file==null||!restore(file,table)){
            table.clear();
            RawDeveloper.bakeRaw(table,params,curves,profile==null?null:profile.nodes,profile==null?0:profile.edge);
            if(file!=null)persist(file,table);
        }
        table.rewind();
        memory.put(id,table);
        return table;
    }
    private static int checksum(ByteBuffer data){
        CRC32 crc=new CRC32();ByteBuffer copy=data.duplicate();copy.rewind();crc.update(copy);
        return (int)crc.getValue();
    }
    private static boolean restore(File file,ByteBuffer data){
        if(file.length()!=BYTES+4)return false;
        try(FileInputStream input=new FileInputStream(file)){
            int expected=new DataInputStream(input).readInt();
            FileChannel channel=input.getChannel();
            while(data.hasRemaining())if(channel.read(data)<=0)return false;
            if(checksum(data)!=expected)return false;
            file.setLastModified(System.currentTimeMillis());
            return true;
        }catch(IOException|SecurityException ignored){return false;}
    }
    private static void persist(File file,ByteBuffer data){
        File dir=file.getParentFile(),tmp=null;
        try{
            if(!dir.isDirectory()&&!dir.mkdirs())return;
            tmp=File.createTempFile("build-",".tmp",dir);
            try(FileOutputStream output=new FileOutputStream(tmp)){
                new DataOutputStream(output).writeInt(checksum(data));
                FileChannel channel=output.getChannel();
                ByteBuffer copy=data.duplicate();copy.rewind();
                while(copy.hasRemaining())if(channel.write(copy)<=0)return;
            }
            if(!tmp.renameTo(file))return;
            File[] all=dir.listFiles();
            if(all==null)return;
            Arrays.sort(all,Comparator.comparingLong(File::lastModified).reversed());
            int count=0;
            for(File entry:all){
                if(entry.getName().endsWith(".tmp")||++count>DISK_LIMIT)entry.delete();
            }
        }catch(IOException|SecurityException ignored){
            // Cache eviction or low disk space must not cancel a photograph.
        }finally{if(tmp!=null)tmp.delete();}
    }
}
