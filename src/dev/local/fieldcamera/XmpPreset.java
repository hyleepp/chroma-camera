package dev.local.fieldcamera;

import android.util.Xml;
import org.xmlpull.v1.*;
import java.io.*;
import java.util.*;

/** Global Camera Raw settings supported by Chroma's local SDR developer. */
final class XmpPreset {
    static final String CRS="http://ns.adobe.com/camera-raw-settings/1.0/";
    static final String RDF="http://www.w3.org/1999/02/22-rdf-syntax-ns#";
    private static final String[] BASIC={"Exposure2012","Contrast2012","Highlights2012","Shadows2012","Whites2012","Blacks2012","Saturation","Vibrance"};
    private static final String[] COLORS={"Red","Orange","Yellow","Green","Aqua","Blue","Purple","Magenta"};
    private static final String[] HSL={"HueAdjustment","SaturationAdjustment","LuminanceAdjustment"};
    static final String[] CURVES={"ToneCurvePV2012","ToneCurvePV2012Red","ToneCurvePV2012Green","ToneCurvePV2012Blue"};
    private static final String[] TONING={"SplitToningShadowHue","SplitToningShadowSaturation","ColorGradeShadowLum",
            "ColorGradeMidtoneHue","ColorGradeMidtoneSat","ColorGradeMidtoneLum","SplitToningHighlightHue","SplitToningHighlightSaturation",
            "ColorGradeHighlightLum","ColorGradeGlobalHue","ColorGradeGlobalSat","ColorGradeGlobalLum","SplitToningBalance","ColorGradeBlending"};
    private static final String[] FINISH={"PostCropVignetteAmount","PostCropVignetteMidpoint","PostCropVignetteFeather","GrainAmount","GrainSize","GrainFrequency"};
    // Some community presets use the panel names instead of Camera Raw's storage names.
    // Keep the canonical field authoritative regardless of XML attribute order.
    static final Map<String,String> ALIASES=new HashMap<>();
    static {
        ALIASES.put("ColorGradeShadowHue","SplitToningShadowHue");
        ALIASES.put("ColorGradeShadowSat","SplitToningShadowSaturation");
        ALIASES.put("ColorGradeHighlightHue","SplitToningHighlightHue");
        ALIASES.put("ColorGradeHighlightSat","SplitToningHighlightSaturation");
        ALIASES.put("ColorGradeBalance","SplitToningBalance");
        ALIASES.put("GrainRoughness","GrainFrequency");
    }
    static final int LIMIT=2*1024*1024, EDGE=33;
    // Preserve the six spatial field IDs 46..51. Only LUT fields go to Recipe.
    static final int REFINE=52, FIELD_COUNT=REFINE+1, PARAM_COUNT=47;
    private static final int REFINE_PARAM=PARAM_COUNT-1;
    final float[] parameters=new float[PARAM_COUNT],curves=new float[4*256];
    final float[] finish={0,50,50,0,25,50};
    private final Set<String> skipped=new LinkedHashSet<>();
    // Source metadata is separate from editable values. An absent curve also renders as identity.
    final XmpInspection source=new XmpInspection();
    XmpRgbTable profile;
    private int understood;
    // Retain the actual knots. Sampling a LUT back into control points loses imported curves.
    final float[][] knots={{0,0,255,255},{0,0,255,255},{0,0,255,255},{0,0,255,255}};
    static String field(int i){
        if(i==REFINE)return "CurveRefineSaturation";
        if(i<8)return BASIC[i];
        if(i<32)return HSL[(i-8)/8]+COLORS[(i-8)%8];
        return i<46?TONING[i-32]:FINISH[i-46];
    }
    float value(int i){
        if(i==REFINE)return parameters[REFINE_PARAM];
        return i<46?parameters[i]:finish[i-46];
    }
    void set(int i,float value){
        if(i==REFINE)parameters[REFINE_PARAM]=value;
        else if(i<46)parameters[i]=value;
        else finish[i-46]=value;
    }
    XmpPreset copy(){
        XmpPreset p=new XmpPreset();
        System.arraycopy(parameters,0,p.parameters,0,parameters.length);
        System.arraycopy(finish,0,p.finish,0,finish.length);
        System.arraycopy(curves,0,p.curves,0,curves.length);
        for(int c=0;c<4;c++)p.knots[c]=knots[c].clone();
        p.skipped.addAll(skipped);p.profile=profile;
        return p;
    }
    boolean same(XmpPreset p){
        return (profile==p.profile || profile!=null && p.profile!=null && profile.id.equals(p.profile.id))
            && Arrays.equals(parameters,p.parameters)&&Arrays.equals(finish,p.finish)&&Arrays.deepEquals(knots,p.knots);
    }
    XmpPreset neutral(){XmpPreset p=new XmpPreset();p.skipped.addAll(skipped);return p;}
    private XmpPreset(){
        parameters[45]=50;
        set(REFINE,100);
        for(int i=0;i<curves.length;i++)curves[i]=(i%256)/255f;
    }
    static XmpPreset read(InputStream input)throws IOException{
        XmpPreset p=new XmpPreset();
        XmpRgbTable.Reader tables=new XmpRgbTable.Reader();
        try{
            XmlPullParser x=Xml.newPullParser();x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true);x.setInput(input,null);
            for(int event=x.nextToken();event!=XmlPullParser.END_DOCUMENT;event=x.nextToken()){
                if(event==XmlPullParser.DOCDECL)throw new IOException("XMP 不支持外部实体或 DTD");
                if(event!=XmlPullParser.START_TAG)continue;
                if(RDF.equals(x.getNamespace()) && "Description".equals(x.getName())){
                    for(int i=0;i<x.getAttributeCount();i++)if(CRS.equals(x.getAttributeNamespace(i)))
                        p.setting(tables,x.getAttributeName(i),x.getAttributeValue(i));
                }else if(CRS.equals(x.getNamespace())){
                    String key=x.getName();int curve=Arrays.asList(CURVES).indexOf(key);
                    if(curve>=0)p.curve(curve,x);
                    else{
                        int depth=x.getDepth();StringBuilder value=new StringBuilder();boolean nested=false;
                        while(x.nextToken()!=XmlPullParser.END_TAG || x.getDepth()!=depth){
                            if(x.getEventType()==XmlPullParser.END_DOCUMENT)throw new IOException("XMP 未闭合");
                            if(x.getEventType()==XmlPullParser.START_TAG)nested=true;
                            if(x.getEventType()==XmlPullParser.TEXT || x.getEventType()==XmlPullParser.CDSECT){
                                if(value.length()+x.getText().length()>LIMIT)throw new IOException("XMP 属性过长");
                                value.append(x.getText());
                            }
                        }
                        p.setting(tables,key,nested?"[结构化设置]":value.toString().trim());
                    }
                }
            }
        }catch(XmlPullParserException|NumberFormatException e){throw new IOException("XMP 预设格式或数值无效",e);}
        p.profile=tables.resolve();
        if(p.profile==null&&p.understood==0)throw new IOException("未找到支持的全局调色参数"+(p.skipped.isEmpty()?"":" · "+p.summary()));
        return p;
    }
    private void setting(XmpRgbTable.Reader tables,String key,String value)throws IOException{
        if(tables.accept(key,value)||key.equals("CompatibleVersion")||key.equals("PresetType")&&value.equals("Look"))return;
        if(key.equals(field(REFINE))){
            float n=Float.parseFloat(value);
            if(!Float.isFinite(n)||n<0||n>100)throw new IOException(key+" 超出 0 到 100 的范围");
            if(source.fields.get(REFINE)&&value(REFINE)!=n)throw new IOException("曲线饱和度设置冲突");
            // A modifier alone is not a tone curve. In particular, zero is meaningful.
            set(REFINE,n==0?0:n);source.fields.set(REFINE);return;
        }
        int i=Arrays.asList(BASIC).indexOf(key);
        if(i<0)for(int group=0;group<3;group++){
            if(!key.startsWith(HSL[group]))continue;
            int color=Arrays.asList(COLORS).indexOf(key.substring(HSL[group].length()));
            if(color>=0){i=8+8*group+color;break;}
        }
        if(i>=0){float n=Float.parseFloat(value);
            if(!Float.isFinite(n) || Math.abs(n)>(i==0?5:100))throw new IOException(key+" 超出支持范围");
            parameters[i]=n;source.fields.set(i);understood++;return;
        }
        String canonical=ALIASES.getOrDefault(key,key);
        int tone=Arrays.asList(TONING).indexOf(canonical);
        if(tone>=0){
            if(!canonical.equals(key)&&source.fields.get(32+tone))return;
            float n=Float.parseFloat(value);boolean hue=tone<12 && tone%3==0;
            float min=tone==12 || tone<12 && tone%3==2?-100:0;
            if(!Float.isFinite(n) || n<min || n>(hue?360:100))throw new IOException(key+" 超出支持范围");
            parameters[32+tone]=n;source.fields.set(32+tone);understood++;return;
        }
        int f=Arrays.asList(FINISH).indexOf(canonical);
        if(f>=0){
            if(!canonical.equals(key)&&source.fields.get(46+f))return;
            float n=Float.parseFloat(value);
            if(!Float.isFinite(n) || n<(f==0?-100:0) || n>100)throw new IOException(key+" 超出支持范围");
            finish[f]=n;source.fields.set(46+f);if(f==0 || f==3)understood++;return;
        }
        if(key.equals("CameraProfile") || key.equals("Look")){skipped.add("Adobe 配置文件");source.skip(key);return;}
        if(key.equals("WhiteBalance") && value.equals("As Shot"))return;
        if(key.equals("PresetType") && !value.equals("Normal")){skipped.add("预设类型 "+value);source.skip(key);return;}
        if(key.matches("Name|Group|Description|ShortName|SortName|Copyright|ContactInfo|UUID|Version|ProcessVersion|PresetType|Cluster|HasSettings|HasCrop|AlreadyApplied|CameraModelRestriction|CameraProfileDigest|ToneCurveName2012|ToneCurveName|ConvertToGrayscale") && !(key.equals("ConvertToGrayscale") && value.equalsIgnoreCase("true")))return;
        if(key.startsWith("Supports") || value.isEmpty() || value.equalsIgnoreCase("false") || value.matches("[+-]?0+(\\.0+)?"))return;
        String label=key.contains("Mask")||key.contains("Correction")?"蒙版或局部修饰":
                key.contains("Profile")?"配置文件":key.contains("WhiteBalance")||key.equals("Temperature")||key.equals("Tint")?"预设白平衡":
                key.contains("Grain")?"颗粒":key.contains("Sharpen")||key.contains("Noise")?"锐化或降噪":key;
        skipped.add(label);source.skip(key);
    }
    private void curve(int channel,XmlPullParser x)throws IOException,XmlPullParserException{
        ArrayList<float[]> points=new ArrayList<>();int depth=x.getDepth();
        while(x.next()!=XmlPullParser.END_TAG || x.getDepth()!=depth){
            if(x.getEventType()==XmlPullParser.END_DOCUMENT)throw new IOException("曲线未闭合");
            if(x.getEventType()!=XmlPullParser.START_TAG || !RDF.equals(x.getNamespace()) || !x.getName().equals("li"))continue;
            String[] fields=x.nextText().trim().split("\\s*[,]\\s*");
            if(fields.length!=2 || points.size()>256)throw new IOException("XMP 曲线格式无效");
            float a=Float.parseFloat(fields[0]),b=Float.parseFloat(fields[1]);
            if(!Float.isFinite(a)||!Float.isFinite(b)||!(a>=0 && a<=255 && b>=0 && b<=255) || !points.isEmpty() && a<=points.get(points.size()-1)[0])throw new IOException("曲线控制点无效");
            points.add(new float[]{a,b});
        }
        if(points.size()<2)throw new IOException("曲线需要两个以上控制点");
        float[] xy=new float[points.size()*2];
        for(int i=0;i<points.size();i++)System.arraycopy(points.get(i),0,xy,2*i,2);
        setCurve(channel,xy);source.curves.set(channel);understood++;
    }
    void setCurve(int channel,float[] xy){
        knots[channel]=xy;
        int j=0;
        for(int v=0;v<256;v++){
            while(j+4<xy.length && xy[j+2]<v)j+=2;
            float t=Math.max(0,Math.min(1,(v-xy[j])/(xy[j+2]-xy[j])));
            curves[256*channel+v]=(xy[j+1]+(xy[j+3]-xy[j+1])*t)/255f;
        }
    }
    String summary(){
        String spatial=(finish[0]!=0 || finish[3]!=0)?"成片另含："+(finish[0]!=0?"暗角 ":"")+(finish[3]!=0?"颗粒":""):"";
        return (spatial+(spatial.isEmpty() || skipped.isEmpty()?"":"\n")+(skipped.isEmpty()?"":"未应用："+android.text.TextUtils.join("、",skipped))).trim();
    }
    Cube draftPreview()throws IOException{return Cube.forPreset(this,RawDeveloper.preview(this,17),17);}
    Cube preview()throws IOException{return Cube.forPreset(this,RawDeveloper.preview(this,EDGE));}
}
