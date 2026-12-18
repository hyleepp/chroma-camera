package dev.local.fieldcamera;

import android.content.*;
import android.graphics.drawable.*;
import android.hardware.camera2.CaptureRequest;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;

final class ProPanel extends LinearLayout {
    enum Control {
        WB("WB","白平衡"), FOCUS("F","对焦"), SHUTTER("S","快门"), ISO("ISO","感光度"), EV("EV","曝光补偿"), METER("测光","测光方式");
        final String tag,title;
        Control(String tag,String title){this.tag=tag;this.title=title;}
    }
    private static final int WHITE=CameraStyle.SILVER, MUTE=CameraStyle.MUTE, ACCENT=CameraStyle.AMBER;
    private static final String[] METER_NAMES={"随对焦","中央重点","点测光"};
    final CameraEngine engine;
    private final Runnable editorChanged;
    private final TextView[] values=new TextView[Control.values().length];
    private final LinearLayout[] buttons=new LinearLayout[Control.values().length];
    final LinearLayout editor;
    private final LinearLayout controls,actions;
    private static final Control[] ORDER={Control.EV,Control.SHUTTER,Control.ISO,Control.WB,Control.FOCUS,Control.METER};
    private final FrameLayout editorHeading;
    private final TextView heading,readout,reset;
    private final ParameterRuler ruler;
    private final View normalShelf;
    private Control open;
    private CameraCatalog.Lens shownLens;
    private ParameterRuler.Scale scale;
    private float ringRemainder;
    private int autoWhiteAnchor;

    ProPanel(Context ctx,CameraEngine engine,View normalShelf,Runnable editorChanged){
        super(ctx);this.engine=engine;this.normalShelf=normalShelf;this.editorChanged=editorChanged;
        setOrientation(VERTICAL);setGravity(Gravity.CENTER);setBackgroundColor(CameraStyle.BLACK);
        controls=new LinearLayout(ctx);addView(controls,new LayoutParams(-1,-1));
        GradientDrawable line=new GradientDrawable();line.setColor(0xff303135);line.setSize(Math.max(1,dp(1)),Math.max(1,dp(1)));
        controls.setDividerDrawable(line);controls.setShowDividers(SHOW_DIVIDER_MIDDLE);controls.setDividerPadding(dp(12));
        for(Control c:ORDER){
            LinearLayout btn=column();btn.setGravity(Gravity.CENTER);btn.setFocusable(true);btn.setContentDescription(c.tag+" "+c.title);

            TextView v=label("自动",16,WHITE);v.setGravity(Gravity.CENTER);
            v.setAutoSizeTextTypeUniformWithConfiguration(10,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            v.setHorizontallyScrolling(false);v.setFontFeatureSettings("tnum");
            TextView key=label(c.tag,11,MUTE);key.setLetterSpacing(.085f);
            if(c!=Control.METER)key.setTypeface(getResources().getFont(R.font.lens_scale));
            btn.addView(key,new LayoutParams(-1,dp(17)));
            btn.addView(v,new LayoutParams(-1,dp(23)));
            values[c.ordinal()]=v;buttons[c.ordinal()]=btn;controls.addView(btn);
            btn.setOnClickListener(view->{if(open==c)collapse();else edit(c);});
        }
        editor=new LinearLayout(ctx);editor.setBackgroundColor(CameraStyle.GRAPHITE);
        editorHeading=new FrameLayout(ctx);
        editorHeading.setOnClickListener(v->collapse());editorHeading.setFocusable(true);
        heading=label("",14,WHITE);heading.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        editorHeading.addView(heading);
        readout=label("",16,ACCENT);readout.setPadding(dp(5),0,dp(5),0);
        readout.setAutoSizeTextTypeUniformWithConfiguration(10,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        readout.setHorizontallyScrolling(false);
        editorHeading.addView(readout);
        actions=new LinearLayout(ctx);
        reset=label("自动",13,WHITE);reset.setFocusable(true);
        reset.setBackground(CameraStyle.bodyKey(reset,1,3,6));reset.setPadding(0,0,0,0);
        reset.setOnClickListener(v->restore());actions.addView(reset,new LayoutParams(dp(44),-1));
        TextView close=label("",16,MUTE);close.setContentDescription("收起刻度尺");
        close.setBackground(CameraStyle.quiet(close,true));
        CameraStyle.above(close,CameraGlyph.Symbol.CLOSE,19,0,WHITE);close.setPadding(0,dp(9),0,0);
        close.setFocusable(true);close.setOnClickListener(v->collapse());actions.addView(close);
        editor.addView(editorHeading);
        ruler=new ParameterRuler(ctx,new ParameterRuler.Listener(){
            public void point(ParameterRuler.Stop stop){showReading(stop.text);}
            public void apply(ParameterRuler.Stop stop,boolean released){applyStop(stop.value,released);}
            public void sync(){syncEditor();}
        });
        editor.addView(ruler);
        arrangement(false);editor.setVisibility(GONE);setVisibility(GONE);
    }
    void arrangement(boolean side){
        controls.setPadding(dp(side?1:5),dp(side?4:2),dp(side?1:5),dp(side?4:2));
        controls.setOrientation(side?VERTICAL:HORIZONTAL);
        for(Control c:ORDER){
            LinearLayout b=buttons[c.ordinal()];
            b.setBackground(CameraStyle.mode(b,side));b.setPadding(0,0,0,0);
            b.setLayoutParams(side?new LayoutParams(-1,0,1):new LayoutParams(0,-1,1));
        }
        editor.setOrientation(VERTICAL);
        editorHeading.setLayoutParams(new LayoutParams(-1,dp(side?64:36)));
        FrameLayout.LayoutParams title=new FrameLayout.LayoutParams(side?-1:-2,side?dp(28):-1,side?Gravity.TOP:Gravity.START);
        title.setMarginStart(side?0:dp(12));heading.setLayoutParams(title);
        heading.setGravity(side?Gravity.CENTER:Gravity.START|Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams value=new FrameLayout.LayoutParams(-1,side?dp(36):-1,side?Gravity.BOTTOM:Gravity.CENTER);
        value.leftMargin=value.rightMargin=side?0:dp(79);readout.setLayoutParams(value);
        ViewGroup owner=side?editor:editorHeading;
        if(actions.getParent()!=owner){
            if(actions.getParent()!=null)((ViewGroup)actions.getParent()).removeView(actions);
            owner.addView(actions);
        }
        actions.setGravity(Gravity.CENTER);actions.setPadding(0,0,side?0:dp(4),0);
        actions.setLayoutParams(side?new LayoutParams(-1,dp(42)):new FrameLayout.LayoutParams(-2,-1,Gravity.END));
        reset.setLayoutParams(side?new LayoutParams(0,-1,1):new LayoutParams(dp(44),-1));
        actions.getChildAt(1).setLayoutParams(side?new LayoutParams(0,-1,1):new LayoutParams(dp(40),-1));
        ruler.vertical(side);ruler.setLayoutParams(new LayoutParams(-1,0,1));
    }
    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout col=new LinearLayout(getContext());col.setOrientation(VERTICAL);return col;}
    private TextView label(String s,int sp,int color){
        TextView v=new TextView(getContext());v.setTypeface(getResources().getFont(R.font.interface_text));v.setText(s);v.setTextSize(sp);v.setTextColor(color);v.setGravity(Gravity.CENTER);
        v.setSingleLine();v.setEllipsize(TextUtils.TruncateAt.END);v.setIncludeFontPadding(false);return v;
    }
    void collapse(){
        if(open==null)return;
        buttons[open.ordinal()].setSelected(false);
        values[open.ordinal()].setTextColor(manual(open)?ACCENT:WHITE);
        open=null;ruler.clear();scale=null;ringRemainder=0;
        editor.setVisibility(GONE);normalShelf.setVisibility(VISIBLE);
        editorChanged.run();
    }
    boolean editing(){return open!=null;}
    void turnRing(float steps){
        if(scale==null || scale.stops.isEmpty() || ruler.held() || !engine.canFocus() || !available(open))return;
        if(steps*ringRemainder<0)ringRemainder=0;
        ringRemainder+=steps;
        int whole=(int)ringRemainder,index=scale.indexOf(rulerValue());
        ringRemainder-=whole;
        int next=Math.max(0,Math.min(scale.stops.size()-1,index+whole));
        if(next!=index){applyStop(scale.stops.get(next).value,true);syncEditor();}
    }
    void show(boolean enabled,boolean active){
        ruler.setEnabled(active);
        if(!enabled || !active)collapse();
        setVisibility(!enabled?GONE:active?VISIBLE:INVISIBLE);
        if(enabled&&active)refresh();
    }
    private boolean available(Control c){
        ProExposure p=engine.pro;
        switch(c){
            case ISO:return p.canSet(true);
            case SHUTTER:return p.canSet(false);
            case EV:return engine.exposureSupported()&&!p.fixed();
            case FOCUS:return engine.focusLimit()>0;
            case WB:
                if(p.temperatureRange!=null)return true;
                if(p.whites!=null)for(int w:p.whites)if(WhiteLight.mode(w)!=null)return true;
                return false;
            default:return p.regions&&!p.fixed();
        }
    }
    private String value(Control c){
        ProExposure p=engine.pro;
        switch(c){
            case WB:return p.kelvin>0?p.kelvin+" K":p.whiteValue()>0?"≈"+p.whiteValue()+" K":"自动";
            case ISO:return p.iso>0?String.valueOf(p.iso):p.meteredIso>0?"A "+p.meteredIso:"自动";
            case SHUTTER:return p.time>0?ProExposure.shutter(p.time):p.meteredTime>0?"A "+ProExposure.shutter(p.meteredTime):"自动";
            case EV:return !engine.exposureSupported()||p.fixed()?"—":String.format(Locale.ROOT,"%+.1f",engine.exposureEv());
            case METER:return p.fixed()?"—":p.regions?METER_NAMES[p.metering]:"自动";
            default:
                int pct=engine.focusPercent();
                if(pct>=0)return pct==0?"∞":pct+"%";
                int[] af=engine.lens.c.get(android.hardware.camera2.CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                return af==null || (af.length==1 && af[0]==CaptureRequest.CONTROL_AF_MODE_OFF)?"固定":"AF";
        }
    }
    private boolean manual(Control c){
        ProExposure p=engine.pro;
        switch(c){
            case ISO:return p.iso>0;
            case SHUTTER:return p.time>0;
            case WB:return p.kelvin>0||p.wb!=CaptureRequest.CONTROL_AWB_MODE_AUTO;
            case EV:return !p.fixed()&&engine.exposureEv()!=0;
            case METER:return !p.fixed()&&p.metering!=0;
            default:return engine.focusPercent()>=0;
        }
    }
    void refresh(){
        if(getVisibility()!=VISIBLE || engine.lens==null)return;
        if(shownLens!=engine.lens){collapse();shownLens=engine.lens;}
        boolean ready=engine.canFocus();
        for(Control c:ORDER){
            int i=c.ordinal();boolean supported=available(c);
            buttons[i].setEnabled(ready&&supported);buttons[i].setAlpha(supported?1f:.68f);
            TextView t=values[i];String s=value(c);
            if(TextUtils.isEmpty(s))s="—";
            if(!TextUtils.equals(s,t.getText())){
                t.setTypeface(getResources().getFont(Character.isIdeographic(s.codePointAt(0)) ? R.font.interface_text : R.font.lens_scale));
                if(s.startsWith("A ")){
                    android.text.SpannableString annotated=new android.text.SpannableString(s);
                    annotated.setSpan(new android.text.style.ForegroundColorSpan(CameraStyle.INDEX),0,1,33);
                    annotated.setSpan(new android.text.style.RelativeSizeSpan(.82f),0,1,33);
                    t.setText(annotated);
                }else t.setText(s);
            }
            int color=open==c || manual(c)?ACCENT:WHITE;if(t.getCurrentTextColor()!=color)t.setTextColor(color);
        }
        if(open!=null && (!ready||!available(open)))collapse();
        syncEditor();
    }
    private long selected(){
        ProExposure p=engine.pro;
        switch(open){
            case ISO:return p.iso;
            case SHUTTER:return p.time;
            case WB:return p.whiteValue();
            case METER:return p.metering;
            case FOCUS:return engine.focusPercent();
            case EV:return Math.round(engine.exposureEv()/engine.lens.evStep);
            default:throw new AssertionError(open);
        }
    }
    private void showReading(String text){
        if(TextUtils.equals(readout.getText(),text))return;
        readout.setTypeface(getResources().getFont(Character.isIdeographic(text.codePointAt(0))?R.font.interface_text:R.font.lens_scale));
        readout.setText(text);
    }
    private void syncEditor(){
        if(open==null || scale==null || ruler.held())return;
        long current=selected();ruler.syncValue(rulerValue());
        String text=value(open);
        if(open==Control.FOCUS && current>=0)text=engine.manualLabel().replace("手动焦点 ","");
        showReading(TextUtils.isEmpty(text)?"—":text);
        reset.setTextColor(manual(open)?WHITE:ACCENT);
    }
    private long rulerValue(){long value=selected();return open==Control.WB && value==0?autoWhiteAnchor:value;}
    private void edit(Control c){
        if(!engine.canFocus()||!available(c))return;
        collapse();open=c;buttons[c.ordinal()].setSelected(true);values[c.ordinal()].setTextColor(ACCENT);
        normalShelf.setVisibility(INVISIBLE);editor.setVisibility(VISIBLE);heading.setText(c.title);
        editorHeading.setContentDescription("收起"+c.title);ruler.setContentDescription(c.title+"刻度尺");
        boolean hasReset=c==Control.EV || c==Control.FOCUS || c==Control.SHUTTER || c==Control.ISO ||
                c==Control.WB && ProExposure.has(engine.pro.whites,CaptureRequest.CONTROL_AWB_MODE_AUTO);
        reset.setVisibility(hasReset?VISIBLE:GONE);reset.setText(c==Control.EV?"归零":"自动");
        reset.setContentDescription(c.title+(c==Control.EV?"归零":"恢复自动"));
        if(c==Control.WB)autoWhiteAnchor=engine.pro.meteredKelvin>0?engine.pro.meteredKelvin:WhiteLight.SUN.k;
        scale=buildScale(c);ruler.bind(scale,rulerValue());syncEditor();editorChanged.run();
    }
    private void restore(){
        if(open==null||!engine.canFocus())return;
        if(open==Control.WB && selected()>0)autoWhiteAnchor=(int)selected();
        long target=open==Control.FOCUS?-1:0;
        applyStop(target,true);syncEditor();
    }
    private ParameterRuler.Scale buildScale(Control c){
        ParameterRuler.Scale model=new ParameterRuler.Scale();
        ProExposure p=engine.pro;
        switch(c){
            case ISO: case SHUTTER:exposureScale(model,c==Control.ISO);break;
            case FOCUS:
                model.add(-1,"AF","AF",0);
                for(int i=0;i<=100;i++){
                    String name=i==0?"∞":i+"%";model.add(i,name,i%10==0?name:null,i==0?48:8);
                }
                break;
            case EV:
                for(int i=engine.lens.evRange.getLower();i<=engine.lens.evRange.getUpper();i++){
                    float ev=i*engine.lens.evStep;String name=String.format(Locale.ROOT,"%+.1f",ev);
                    boolean whole=Math.abs(ev-Math.round(ev))<.01f;
                    model.add(i,name,whole||i==engine.lens.evRange.getLower()||i==engine.lens.evRange.getUpper()?name:null,22);
                }
                break;
            case WB:
                TreeSet<Integer> temperatures=new TreeSet<>();
                if(p.temperatureRange!=null){
                    int lo=p.temperatureRange.getLower(),hi=p.temperatureRange.getUpper();
                    temperatures.add(lo);temperatures.add(hi);
                    for(long k=(lo+99L)/100*100;k<=hi;k+=100)temperatures.add((int)k);
                }else for(WhiteLight light:WhiteLight.values())if(ProExposure.has(p.whites,light.mode))temperatures.add(light.k);
                int previous=0;
                for(int k:temperatures){
                    WhiteLight light=WhiteLight.at(k);
                    boolean major=light!=null || k%500==0 || k==temperatures.first() || k==temperatures.last();
                    if(major && light==null)for(WhiteLight nearby:WhiteLight.values())
                        if(temperatures.contains(nearby.k) && Math.abs(k-nearby.k)<350){major=false;break;}
                    String name=(p.temperatureRange==null?"≈":"")+k+" K";
                    android.graphics.drawable.Drawable icon=light==null?null:getResources().getDrawable(light.icon,getContext().getTheme());
                    if(icon!=null)icon.setBounds(0,0,24,24);
                    model.add(k,name,major?String.valueOf(k):null,(k-previous)*.13f,icon,light==null?name:name+" · "+light.label);
                    previous=k;
                }
                break;
            case METER:
                for(int i=0;i<METER_NAMES.length;i++)model.add(i,METER_NAMES[i],METER_NAMES[i],88);
                break;
        }
        return model;
    }
    private void exposureScale(ParameterRuler.Scale model,boolean iso){
        ProExposure p=engine.pro;
        long lo=iso?p.isoRange.getLower():p.timeRange.getLower(),hi=iso?p.isoRange.getUpper():p.timeRange.getUpper();
        TreeSet<Long> stops=new TreeSet<>();
        Set<Long> majorShutters=new HashSet<>();
        if(iso){
            for(long n:new long[]{6,8,10,12,16,20,25,32,40,50,64,80,100,125,160,200,250,320,400,500,640,800,1000,1250,1600,2000,2500,3200,4000,5000,6400,8000,10000,12800,16000,20000,25600,32000,40000,51200,64000,80000,102400})stops.add(n);
            for(long base=204800;base/2<hi;base*=2){
                stops.add(base*5/8);stops.add(base*25/32);stops.add(base);
            }
        }else{
            for(int d:new int[]{64000,32000,16000,8000,4000,2000,1000,500,250,125,60,30,15,8,4,2})majorShutters.add(1_000_000_000L/d);
            for(int sec:new int[]{1,2,4,8,15,30,60,120})majorShutters.add(sec*1_000_000_000L);
            for(int d:new int[]{64000,50000,40000,32000,25000,20000,16000,12800,10000,8000,6400,5000,4000,3200,2500,2000,1600,1250,1000,800,640,500,400,320,250,200,160,125,100,80,60,50,40,30,25,20,15,13,10,8,6,5,4,3,2})stops.add(1_000_000_000L/d);
            for(double seconds:new double[]{.4,.6,.8,1,1.3,1.6,2,2.5,3,4,5,6,8,10,13,15,20,25,30,40,50,60,80,100,120})stops.add(Math.round(seconds*1e9));
        }
        stops.add(lo);stops.add(hi);if(selected()>0)stops.add(selected());
        model.add(0,"自动","A",0);
        int ordinal=0;
        for(long v:stops.subSet(lo,true,hi,true)){
            String name=iso?String.valueOf(v):ProExposure.shutter(v);
            boolean major=iso?(v%100==0 && Long.bitCount(v/100)==1)||v==25||v==50:majorShutters.contains(v);
            model.add(v,name,major||v==lo||v==hi?name:null,ordinal++==0?48:22);
        }
    }
    private void applyStop(long v,boolean released){
        if(open==null || !engine.canFocus() || !available(open) || selected()==v)return;
        ProExposure p=engine.pro;
        switch(open){
            case ISO:case SHUTTER:
                boolean iso=open==Control.ISO,wasFixed=p.fixed(),wasSlow=p.time>ProExposure.PREVIEW_LIMIT;
                if(!p.choose(iso,v)){
                    if(released)engine.proNotice("正在读取当前曝光，请稍后再选");return;
                }
                engine.proChanged();
                if(!wasFixed&&p.fixed()&&!p.hasPriority(iso?1:2))engine.proNotice("手动曝光已锁定 ISO 和快门");
                if(!wasSlow&&p.time>ProExposure.PREVIEW_LIMIT)engine.proNotice("慢门取景提速，成片使用所选快门");
                break;
            case EV:engine.exposureValue((int)v);break;
            case FOCUS:engine.focusPercent((int)v);break;
            case METER:p.metering=(int)v;engine.proChanged();break;
            case WB:
                if(p.chooseWhite((int)v))engine.proChanged();
                break;
        }
    }
}
