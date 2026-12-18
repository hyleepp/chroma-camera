package dev.local.fieldcamera;

import java.io.*;
import java.util.Arrays;
import java.util.StringTokenizer;

/** A .cube lookup in the encoded RGB values of an SDR JPEG. Red varies fastest in a 3D table. */
final class Cube {
    static final int MAX_BYTES = 64 * 1024 * 1024;
    final XmpPreset preset;
    static Cube forPreset(XmpPreset preset,float[] grid){return forPreset(preset,grid,XmpPreset.EDGE);}
    static Cube forPreset(XmpPreset preset,float[] grid,int size){
        float[] lo={0,0,0}, hi={1,1,1};
        return new Cube(null,grid,size,lo,hi,lo,hi,preset);
    }
    final int edge;
    final boolean simpleGrid;
    final float[] rgb;
    private final int[][] base = new int[3][256];
    private final float[][] frac = new float[3][256];
    private final int[][] curveOnly = new int[3][256];

    private Cube(float[] curve, float[] grid, int n, float[] inMin, float[] inMax,
                 float[] gridMin, float[] gridMax,XmpPreset preset) {
        this.preset=preset;
        edge=n; rgb=grid;
        simpleGrid=curve==null && Arrays.equals(gridMin,new float[]{0,0,0})
                && Arrays.equals(gridMax,new float[]{1,1,1});
        for(int c=0;c<3;c++) for(int k=0;k<256;k++) {
            float value=k/255f;
            if(curve!=null) {
                int last=curve.length/3-1;
                float pos=unit(value,inMin[c],inMax[c])*last;
                int i=Math.min((int)pos,last-1);
                float a=curve[3*i+c], b=curve[3*i+3+c];
                value=a+(pos-i)*(b-a);
            }
            if(grid==null) {curveOnly[c][k]=channel(value); continue;}
            float pos=unit(value,gridMin[c],gridMax[c])*(n-1);
            int i=Math.min((int)pos,n-2);
            base[c][k]=i*3*(c==0?1:c==1?n:n*n);
            frac[c][k]=pos-i;
        }
    }
    float[] previewShaper() {
        float[] values = new float[256 * 3];
        for (int c = 0; c < 3; c++) {
            int stride = 3 * (c == 0 ? 1 : c == 1 ? edge : edge * edge);
            for (int k = 0; k < 256; k++) {
                values[k * 3 + c] = edge == 0 ? curveOnly[c][k] / 255f
                        : (base[c][k] / stride + frac[c][k]) / (edge - 1);
            }
        }
        return values;
    }
    private static float unit(float x,float lo,float hi){return Math.max(0f,Math.min(1f,(x-lo)/(hi-lo)));}
    private static int channel(float v){return Math.min(255,Math.max(0,(int)(v*255f+.5f)));}
    private static float val(String s) {
        float f=Float.parseFloat(s);
        if(!Float.isFinite(f)) throw new NumberFormatException();
        return f;
    }
    private static void triplet(StringTokenizer t,float[] to) {
        for(int c=0;c<3;c++) to[c]=val(t.nextToken());
    }
    static Cube parse(InputStream input) throws IOException {
        BufferedReader reader=new BufferedReader(new InputStreamReader(input,"UTF-8"),65536);
        float[] lo={0,0,0},hi={1,1,1}, lo1=lo.clone(),hi1=hi.clone(),lo3=lo.clone(),hi3=hi.clone();
        boolean range1=false,range3=false; int edge=0,lineNo=0,items=0;
        float[] curve=null,grid=null;
        String line;
        while((line=reader.readLine())!=null) {
            lineNo++;
            if((lineNo & 255)==0 && Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            if(lineNo==1 && line.startsWith("\ufeff")) line=line.substring(1);
            int comment=line.indexOf('#'); if(comment>=0) line=line.substring(0,comment);
            StringTokenizer t=new StringTokenizer(line);
            if(!t.hasMoreTokens()) continue;
            String first=t.nextToken();
            try {
                switch(first) {
                case "TITLE":continue;
                case "DOMAIN_MIN":triplet(t,lo);break;
                case "DOMAIN_MAX":triplet(t,hi);break;
                case "LUT_1D_INPUT_RANGE":Arrays.fill(lo1,val(t.nextToken()));Arrays.fill(hi1,val(t.nextToken()));range1=true;break;
                case "LUT_3D_INPUT_RANGE":Arrays.fill(lo3,val(t.nextToken()));Arrays.fill(hi3,val(t.nextToken()));range3=true;break;
                case "LUT_1D_SIZE":{
                    int n=Integer.parseInt(t.nextToken());
                    if(n<2||n>65536||curve!=null||items!=0) throw new IllegalArgumentException();
                    curve=new float[3*n];break;
                }
                case "LUT_3D_SIZE":{
                    edge=Integer.parseInt(t.nextToken());
                    if(edge<2||edge>128||grid!=null||items!=0) throw new IllegalArgumentException();
                    grid=new float[3*edge*edge*edge];break;
                }
                default:{
                    int curveLen=curve==null?0:curve.length;
                    float[] dest=items<curveLen?curve:grid; int idx=items<curveLen?items:items-curveLen;
                    if(dest==null || idx+2>=dest.length) throw new IllegalArgumentException();
                    dest[idx]=val(first); dest[idx+1]=val(t.nextToken()); dest[idx+2]=val(t.nextToken());items+=3;
                }}
                if(t.hasMoreTokens()) throw new IllegalArgumentException();
            } catch(RuntimeException ex) {throw new IOException("CUBE 第 "+lineNo+" 行的格式、尺寸或数值无效");}
        }
        if(items==0||items!=(curve==null?0:curve.length)+(grid==null?0:grid.length))
            throw new IOException("CUBE 的数据行数与声明的尺寸不一致");
        if(!range1) {lo1=lo;hi1=hi;}
        if(!range3 && curve==null) {lo3=lo;hi3=hi;}
        for(int i=0;i<3;i++) if(hi1[i]<=lo1[i]||hi3[i]<=lo3[i]) throw new IOException("CUBE 输入范围无效");
        return new Cube(curve,grid,edge,lo1,hi1,lo3,hi3,null);
    }
    // Keep the carousel cache bounded even with several 65³ or 128³ imports.
    Cube thumbnail(){
        if(edge<=17)return this;
        int n=17;
        int[] samples=new int[n*n*n];
        int index=0;
        for(int b=0;b<n;b++)for(int g=0;g<n;g++)for(int r=0;r<n;r++)
            samples[index++]=0xff000000|(((r*255+8)/16)<<16)|(((g*255+8)/16)<<8)|((b*255+8)/16);
        apply(samples,samples.length);
        float[] grid=new float[samples.length*3];
        index=0;
        for(int pixel:samples){
            grid[index++]=((pixel>>>16)&255)/255f;
            grid[index++]=((pixel>>>8)&255)/255f;
            grid[index++]=(pixel&255)/255f;
        }
        float[] lo={0,0,0},hi={1,1,1};
        return new Cube(null,grid,n,lo,hi,lo,hi,null);
    }
    // Tetrahedral interpolation, with channel positions prepared once at import.
    void apply(int[] pixels,int count) {
        final int dr=3,dg=3*edge,db=dg*edge;
        for(int i=0;i<count;i++) {
            int p=pixels[i],r=(p>>>16)&255,g=(p>>>8)&255,b=p&255;
            if(rgb==null) {
                pixels[i]=0xff000000|(curveOnly[0][r]<<16)|(curveOnly[1][g]<<8)|curveOnly[2][b];continue;
            }
            int a=base[0][r]+base[1][g]+base[2][b];
            float x=frac[0][r],y=frac[1][g],z=frac[2][b],large,mid,small;int v,w;
            if(x>=y) {
                if(y>=z) {v=dr;w=dr+dg;large=x;mid=y;small=z;}
                else if(x>=z) {v=dr;w=dr+db;large=x;mid=z;small=y;}
                else {v=db;w=dr+db;large=z;mid=x;small=y;}
            } else if(x>=z) {v=dg;w=dg+dr;large=y;mid=x;small=z;}
            else if(y>=z) {v=dg;w=dg+db;large=y;mid=z;small=x;}
            else {v=db;w=db+dg;large=z;mid=y;small=x;}
            int last=a+dr+dg+db;v+=a;w+=a;
            float w0=1-large,w1=large-mid,w2=mid-small;
            int rr=channel(rgb[a]*w0+rgb[v]*w1+rgb[w]*w2+rgb[last]*small);
            int gg=channel(rgb[a+1]*w0+rgb[v+1]*w1+rgb[w+1]*w2+rgb[last+1]*small);
            int bb=channel(rgb[a+2]*w0+rgb[v+2]*w1+rgb[w+2]*w2+rgb[last+2]*small);
            pixels[i]=0xff000000|(rr<<16)|(gg<<8)|bb;
        }
    }
}
