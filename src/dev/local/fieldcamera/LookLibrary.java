package dev.local.fieldcamera;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import java.io.*;
import java.text.Collator;
import java.util.*;

/** Imported and bundled looks share the same content IDs, aliases and non-destructive edits. */
final class LookLibrary {
    // SHA-256 IDs match LookImport. A previously imported copy takes precedence.
    private static final Map<String,String> examples=new LinkedHashMap<>();
    static {
        examples.put("a8605b25c3aa04ecd3a90533607dbba6c53eb66ec0f288668c30f4cc07db3971.xmp","Kodak Gold 200");
        examples.put("f64f6b6f5d6e220827b7e67ed42b859161e4a00b77d90e493b7cebb14ec372e9.xmp","Fujifilm Pro 400H");
    }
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
    private final AssetManager assets;
    private final File folder,edits,cacheDir;
    private static final Object xmpLock=new Object();

    LookLibrary(Context app,SharedPreferences prefs){
        this.prefs=prefs;assets=app.getAssets();folder=new File(app.getFilesDir(),"looks");
        edits=new File(app.getFilesDir(),"look-edits");cacheDir=app.getCacheDir();
    }
    String name(String id){
        return prefs.getString("alias."+id,prefs.getString("name."+id,examples.getOrDefault(id,id)));
    }
    boolean example(String id){return examples.containsKey(id);}
    private boolean visibleExample(String id){
        return example(id)&&!prefs.getBoolean("hidden."+id,false);
    }
    boolean contains(String id){
        return visibleExample(id)||(new File(id).getName().equals(id)&&new File(folder,id).isFile());
    }
    boolean missingExamples(){
        for(String id:examples.keySet())if(!contains(id))return true;
        return false;
    }
    void restoreExamples(){
        SharedPreferences.Editor changes=prefs.edit();
        for(String id:examples.keySet())changes.remove("hidden."+id);
        changes.apply();
    }

    boolean edited(String id){return prefs.getBoolean("edited."+id,false);}
    long revision(String id){return prefs.getLong("revision."+id,0);}
    private InputStream source(String id)throws IOException{
        if(!id.endsWith(".xmp") || !new File(id).getName().equals(id))throw new IOException("无效的预设");
        File original=new File(folder,id);
        if(original.isFile())return new BufferedInputStream(new FileInputStream(original));
        if(visibleExample(id))return assets.open("examples/"+examples.get(id)+".xmp");
        throw new FileNotFoundException("预设已移除");
    }
    XmpPreset original(String id)throws IOException{
        try(InputStream in=source(id)){return XmpPreset.read(in);}
    }
    byte[] export(String id,XmpPreset base,XmpPreset draft)throws IOException{
        String notice=null;
        if(example(id))try(BufferedReader reader=new BufferedReader(new InputStreamReader(
                assets.open("licenses/EmulsionPresets-MIT.txt"),java.nio.charset.StandardCharsets.UTF_8))){
            StringBuilder text=new StringBuilder("Based on peva3/EmulsionPresets\n");
            for(String line;(line=reader.readLine())!=null;)text.append(line).append('\n');
            notice=text.toString();
        }
        try(InputStream in=source(id)){return XmpDocument.write(in,base,draft,name(id)+"-Edit",notice);}
    }

    // Only the private edited copy changes. Build and validate both tables before publishing anything.
    void saveEdit(String id,XmpPreset base,XmpPreset draft)throws IOException{
        File dest=new File(edits,id);
        boolean reset=base.same(draft);
        byte[] packet;
        try(InputStream in=source(id)){packet=reset?null:XmpDocument.write(in,base,draft,null,null);}
        XmpPreset verified=reset?base:XmpPreset.read(new ByteArrayInputStream(packet));
        Cube table=verified.preview();
        RawLookCache.obtain(cacheDir,verified);
        synchronized(xmpLock){
            if(!contains(id))throw new IOException("预设已移除");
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
        // Restoring an example must not reuse an edited thumbnail cached in this activity.
        if(example(id))edit.putBoolean("hidden."+id,true).putLong("revision."+id,revision(id)+1);
        if(id.equals(prefs.getString("lut","")))edit.remove("lut");
        edit.apply();tables.remove(id);
        return true;
    }

    Cube read(String id)throws IOException{
        if(id.endsWith(".xmp"))synchronized(xmpLock){
            if(!contains(id))throw new FileNotFoundException("预设已移除");
            File edited=new File(edits,id);
            Cube parsed=tables.get(id);
            if(parsed==null){
                try(InputStream in=edited.isFile()?new BufferedInputStream(new FileInputStream(edited)):source(id)){
                    parsed=XmpPreset.read(in).preview();
                }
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
    String[] sorted(){
        String[] files=folder.list((dir,n)->n.endsWith(".cube") || n.endsWith(".xmp"));
        List<String> ids=new ArrayList<>();
        if(files!=null)Collections.addAll(ids,files);
        Collator order=Collator.getInstance();
        ids.sort((a,b)->{
            int byName=order.compare(name(a),name(b));
            return byName!=0?byName:a.compareTo(b);
        });
        // Keep the user's collection first. Never copy or compile examples on camera startup.
        for(String id:examples.keySet())if(visibleExample(id)&&!ids.contains(id))ids.add(id);
        return ids.toArray(new String[0]);
    }
}
