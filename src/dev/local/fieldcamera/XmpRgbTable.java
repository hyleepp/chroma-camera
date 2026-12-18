package dev.local.fieldcamera;

import java.io.*;
import java.nio.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** An embedded Adobe RGBTable v1. Immutable, shared by all history snapshots of the look. */
final class XmpRgbTable {
    private static final String BASE85="0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ.-:+=^!/*?`'|()[]{}@%$#";
    private static final int MAX_SIZE=16+6*32*32*32+32;
    final int edge;
    final String id;
    final ByteBuffer nodes;
    private XmpRgbTable(int n,String key,ByteBuffer table){
        edge=n;id=key;nodes=table.asReadOnlyBuffer().order(ByteOrder.nativeOrder());
    }

    // The reference and the data are separate properties. Order, XML prefix and
    // attribute vs element syntax must not affect which table is selected.
    static final class Reader {
        private String id;
        private final Map<String,String> payloads=new HashMap<>();
        boolean accept(String key,String value)throws IOException{
            if(key.equals("RGBTable")){
                String ref=value.trim().toUpperCase(Locale.ROOT);
                if(!ref.matches("[0-9A-F]{32}") || id!=null&&!id.equals(ref))throw new IOException("XMP 内嵌色表引用无效");
                id=ref;return true;
            }
            if(!key.startsWith("Table_")||key.length()!=38)return false;
            String ref=key.substring(6).toUpperCase(Locale.ROOT);
            String previous=payloads.put(ref,value);
            if(previous!=null&&!value.equals(previous))throw new IOException("XMP 存在冲突的色表数据");
            return true;
        }
        XmpRgbTable resolve()throws IOException{
            if(id==null)return null;
            String data=payloads.get(id);
            if(data==null)throw new IOException("XMP 引用了缺失的 RGBTable，请提供包含色表的配置文件");
            return decode(id,data);
        }
    }
    // Least significant digit first, with 2/3/4 digits in a final partial group.
    private static byte[] unpack(String text)throws IOException{
        if(text.length()>XmpPreset.LIMIT)throw new IOException("XMP 内嵌色表过大");
        byte[] packed=new byte[text.length()/5*4+4];
        int used=0,digits=0;
        long word=0,factor=1;
        for(int i=0;i<=text.length();i++){
            if(i<text.length()){
                char c=text.charAt(i);
                if(c==' '||c=='\t'||c=='\r'||c=='\n')continue;
                int v=BASE85.indexOf(c);
                if(v<0)throw new IOException("RGBTable 编码无效");
                word+=v*factor;factor*=85;
                if(++digits<5)continue;
            }else if(digits==0)break;
            if(digits<2||word>=(1L<<(8*(digits-1))))throw new IOException("RGBTable 数据不完整");
            for(int j=1;j<digits;j++){packed[used++]=(byte)word;word>>>=8;}
            digits=0;factor=1;word=0;
        }
        if(used<=4)throw new IOException("RGBTable 数据缺失");
        int size=ByteBuffer.wrap(packed).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if(size<44||size>MAX_SIZE)throw new IOException("RGBTable 尺寸超出支持范围");
        Inflater decoder=new Inflater();
        try{
            decoder.setInput(packed,4,used-4);
            byte[] data=new byte[size];
            int n=0;
            while(n<size){
                int count=decoder.inflate(data,n,size-n);
                if(count==0)break;
                n+=count;
            }
            if(n!=size||!decoder.finished()||decoder.getRemaining()!=0)throw new IOException("RGBTable 长度不符");
            return data;
        }catch(DataFormatException e){throw new IOException("RGBTable 压缩数据无效",e);}
        finally{decoder.end();}
    }
    private static XmpRgbTable decode(String id,String text)throws IOException{
        byte[] bytes=unpack(text);
        try{
            // The format references an MD5 of the uncompressed little-endian record.
            byte[] hash=MessageDigest.getInstance("MD5").digest(bytes);
            for(int i=0;i<16;i++)if((hash[i]&255)!=Integer.parseInt(id.substring(i*2,i*2+2),16))
                throw new IOException("RGBTable 校验失败，色表与引用不一致");
        }catch(NoSuchAlgorithmException e){throw new IOException(e);}
        ByteBuffer in=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if(in.getInt()!=1||in.getInt()!=1||in.getInt()!=3)throw new IOException("目前支持三维 RGBTable v1");
        int n=in.getInt();
        if(n<2||n>32)throw new IOException("RGBTable 网格尺寸无效");
        int nodes=n*n*n,meta=16+nodes*6;
        if(bytes.length!=meta+28&&bytes.length!=meta+32)throw new IOException("RGBTable 网格长度无效");
        if(in.getInt(meta)!=0||in.getInt(meta+4)!=1)throw new IOException("该 RGBTable 使用了暂不支持的色彩空间，目前支持 sRGB");
        int gamut=in.getInt(meta+8);
        double low=in.getDouble(meta+12),high=in.getDouble(meta+20);
        if((gamut!=0&&gamut!=1)||!(low>=0&&low<=1&&high>=1&&Double.isFinite(high)))
            throw new IOException("RGBTable 元数据无效");
        // File order is blue-fastest with residuals modulo 65536. Chroma's
        // tetrahedral sampler takes red-fastest, native-order float4 nodes.
        int[] ramp=new int[n];
        for(int i=0;i<n;i++)ramp[i]=(65535*i+n/2)/(n-1);
        ByteBuffer out=ByteBuffer.allocateDirect(nodes*16).order(ByteOrder.nativeOrder());
        for(int r=0;r<n;r++)for(int g=0;g<n;g++)for(int b=0;b<n;b++){
            int offset=((b*n+g)*n+r)*16;
            out.putFloat(offset,((in.getShort()+ramp[r])&65535)/65535f);
            out.putFloat(offset+4,((in.getShort()+ramp[g])&65535)/65535f);
            out.putFloat(offset+8,((in.getShort()+ramp[b])&65535)/65535f);
        }
        return new XmpRgbTable(n,id,out);
    }
}
