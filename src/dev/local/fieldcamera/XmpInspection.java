package dev.local.fieldcamera;

import java.util.*;

/** Read-only diagnostics for the original file, populated by the renderer's own parser. */
final class XmpInspection {
    private static final String[] LIGHT={"曝光","对比度","高光","阴影","白色色阶","黑色色阶","饱和度","自然饱和度"};
    private static final String[] CHANNEL={"RGB 综合","红","绿","蓝"};
    private static final String[] BAND={"红","橙","黄","绿","青","蓝","紫","洋红"};
    private static final String[] ZONE={"阴影","中间调","高光","全局"};
    final BitSet fields=new BitSet(XmpPreset.FIELD_COUNT),curves=new BitSet(4);
    private final Map<String,List<String>> skipped=new LinkedHashMap<>();
    private boolean truncated;
    void skip(String key){
        // Only share field names. Never copy arbitrary values, embedded profiles or paths.
        String category=key.startsWith("ToneCurve")?"其他点曲线":
                key.startsWith("Parametric")?"参数曲线":
                key.contains("Profile")||key.equals("Look")?"配置文件":
                key.matches("(Red|Green|Blue)(Hue|Saturation)|ShadowTint")?"相机校准":
                key.contains("Mask")||key.contains("Correction")?"局部调整":
                key.contains("WhiteBalance")||key.equals("Temperature")||key.equals("Tint")?"预设白平衡":"其他";
        List<String> list=skipped.computeIfAbsent(category,k->new ArrayList<>());
        if(key.length()>64 || list.size()>=12){truncated=true;return;}
        if(!list.contains(key))list.add(key);
    }

    private static boolean linear(XmpPreset p,int c){
        for(int i=0;i<256;i++)if(Math.abs(p.curves[c*256+i]-i/255f)>1e-6f)return false;
        return true;
    }
    String curveStatus(XmpPreset p,int c){
        if(!curves.get(c)){
            List<String> keys=skipped.get("其他点曲线");
            String legacy=XmpPreset.CURVES[c].replace("PV2012","");
            if(keys!=null && (keys.contains(legacy)||keys.contains(XmpPreset.CURVES[c])))return "有数据，未应用";
            return "未写入";
        }
        int points=p.knots[c].length/2;
        return (linear(p,c)?"线性原值":"已调整")+" · "+points+" 点";
    }
    private String empty(int first,int last){
        int index=fields.nextSetBit(first);
        return index>=0 && index<last?"均为默认值":"未写入";
    }
    private static String num(float value){
        return (value>0?"+":"")+(value==(int)value?Integer.toString((int)value):Float.toString(value));
    }
    private String group(XmpPreset p,int first,int last){
        List<String> values=new ArrayList<>();
        for(int i=first;i<last;i++)if(p.value(i)!=0)values.add(LIGHT[i]+" "+num(p.value(i)));
        return values.isEmpty()?empty(first,last):String.join("、",values);
    }
    String report(XmpPreset p){
        StringBuilder out=new StringBuilder();
        if(p.profile!=null)out.append("内嵌色表  /  RGBTable\n已应用 · ").append(p.profile.edge).append("³ · sRGB\n\n");
        out.append("点曲线  /  PV2012");
        for(int c=0;c<4;c++)out.append("\n").append(CHANNEL[c]).append("　").append(curveStatus(p,c));
        if(fields.get(XmpPreset.REFINE)){
            float n=p.value(XmpPreset.REFINE);
            out.append("\n曲线饱和度　").append(n==(int)n?Integer.toString((int)n):Float.toString(n));
            if(!curves.get(0)||linear(p,0))out.append(" · 综合曲线未调整，无影响");
            else out.append(n==100?" · 默认值":" · 已近似应用");
        }
        out.append("\n\n光线与色彩\n光线　").append(group(p,0,6)).append("\n基础色彩　").append(group(p,6,8));
        List<String> mixer=new ArrayList<>();
        for(int i=0;i<8;i++){
            float h=p.value(8+i),s=p.value(16+i),l=p.value(24+i);
            if(h!=0||s!=0||l!=0)mixer.add(BAND[i]+" "+num(h)+" / "+num(s)+" / "+num(l));
        }
        out.append("\n混色　").append(mixer.isEmpty()?empty(8,32):"色相 / 饱和度 / 明亮度\n"+String.join("\n",mixer));
        List<String> zones=new ArrayList<>();
        for(int i=0;i<4;i++){
            int k=32+i*3;
            float h=p.value(k),s=p.value(k+1),l=p.value(k+2);
            if(h==0&&s==0&&l==0)continue;
            String tint=s!=0?"色相 "+num(h)+"° · 饱和度 "+num(s):"饱和度 0，不染色";
            zones.add(ZONE[i]+"　"+tint+(l==0?"":" · 明亮度 "+num(l)));
        }
        if(p.value(44)!=0 || p.value(45)!=50)zones.add("平衡 "+num(p.value(44))+" · 混合 "+num(p.value(45)));
        out.append("\n分级").append(zones.isEmpty()?"　"+empty(32,46):"\n"+String.join("\n",zones));
        if(p.value(46)!=0||p.value(49)!=0)out.append("\n效果　暗角 ").append(num(p.value(46))).append(" · 颗粒 ").append(num(p.value(49)));
        if(skipped.isEmpty()&&!truncated)return out.append("\n\n未应用项\n无").toString();
        out.append("\n\n识别到但未应用");
        for(Map.Entry<String,List<String>> e:skipped.entrySet())
            out.append("\n").append(e.getKey()).append("　").append(String.join("、",e.getValue()));
        if(truncated)out.append("\n部分字段名已省略");
        return out.toString();
    }
}
