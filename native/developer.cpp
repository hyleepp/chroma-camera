#include <jni.h>
#include <android/bitmap.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <algorithm>
#include <array>
#include <cmath>
#include <memory>
#include "libraw/libraw.h"
#include "base_exposure.h"
#include "raw_look.h"

namespace {
float unit(float v) {return std::clamp(v,0.f,1.f);}
float encode(float v) {return v<=.0031308f?12.92f*v:1.055f*std::pow(v,1.f/2.4f)-.055f;}
float decodeSrgb(float v) {return v<=.04045f?v/12.92f:std::pow((v+.055f)/1.055f,2.4f);}
jobject fail(JNIEnv* env,const char* why){
    if(!env->ExceptionCheck())env->ThrowNew(env->FindClass("java/io/IOException"),why);
    return nullptr;
}
constexpr int paramCount=47; // XmpPreset.PARAM_COUNT, CurveRefineSaturation at offset 46
struct Recipe {
    float basic[paramCount],curves[1024],gain,tint[4][3]{};
    float refine;
    rawlook::Table profile{nullptr};
    int profileEdge=0;
    bool attach(JNIEnv* env,jobject buffer,int edge){
        if(!buffer)return edge==0;
        if(edge<2||edge>32||env->GetDirectBufferCapacity(buffer)!=edge*edge*edge*16)return false;
        profile.data=static_cast<const unsigned char*>(env->GetDirectBufferAddress(buffer));
        profileEdge=edge;
        return profile.data!=nullptr;
    }
    bool mix,toning=false;
    Recipe(JNIEnv* env,jfloatArray parameters,jfloatArray points){
        env->GetFloatArrayRegion(parameters,0,paramCount,basic);
        env->GetFloatArrayRegion(points,0,1024,curves);
        refine=basic[46]/100.f;
        // A linear master cannot affect saturation, even with non-linear channel curves.
        if(refine<1.f){
            int i=0;
            while(i<256 && std::abs(curves[i]-i/255.f)<=1e-6f)++i;
            if(i==256)refine=1.f;
        }
        gain=std::exp2(basic[0]);
        mix=std::any_of(basic+8,basic+32,[](float v){return v!=0;});
        for(int i=1;i<32;i++)basic[i]*=.01f;
        for(int i=0;i<4;i++){
            int k=32+i*3;float h=basic[k]/60,sat=basic[k+1]*.003f,lum=basic[k+2]*.003f;
            float wheel[3];
            for(int c=0;c<3;c++)wheel[c]=unit(std::abs(std::fmod(h+(c==0?0:c==1?4:2),6.f)-3)-1);
            float luma=.2126f*wheel[0]+.7152f*wheel[1]+.0722f*wheel[2];
            for(int c=0;c<3;c++)tint[i][c]=(wheel[c]-luma)*sat+lum;
            toning|=sat!=0 || lum!=0;
        }
    }
    float curve(float v,int c)const{
        float f=unit(v)*255;int i=std::min(254,(int)f);const float* p=curves+c*256;
        return p[i]+(p[i+1]-p[i])*(f-i);
    }
    void pointCurves(float& r,float& g,float& b)const{
        float cr=curve(r,0),cg=curve(g,0),cb=curve(b,0);
        if(refine<1.f && !(r==g && g==b)){
            // Approximate Lightroom's luminance-only endpoint in the recipe's
            // encoded sRGB. Translate the input to the master's new luma, then
            // shrink chroma uniformly only if needed to stay inside the gamut.
            float src=.2126f*r+.7152f*g+.0722f*b;
            float dst=unit(.2126f*cr+.7152f*cg+.0722f*cb);
            float lo=src-std::min({r,g,b}),hi=std::max({r,g,b})-src;
            float scale=1.f;
            if(lo>dst)scale=dst/lo;
            if(hi>1.f-dst)scale=std::min(scale,(1.f-dst)/hi);
            auto blend=[&](float input,float mapped){
                float lumOnly=dst+(input-src)*scale;
                return unit(lumOnly+refine*(mapped-lumOnly));
            };
            cr=blend(r,cr);cg=blend(g,cg);cb=blend(b,cb);
        }
        r=curve(cr,1);g=curve(cg,2);b=curve(cb,3);
    }
    void colors(float& r,float& g,float& b)const{
        float high=std::max({r,g,b}),low=std::min({r,g,b}),d=high-low;
        if(d<=.00001f)return;
        float h=60*(high==r?(g-b)/d:high==g?2+(b-r)/d:4+(r-g)/d);
        if(h<0)h+=360;
        constexpr int bands[]={0,30,60,120,180,240,270,300,360};
        int i=0;while(i<7 && h>=bands[i+1])i++;
        float t=(h-bands[i])/(bands[i+1]-bands[i]); int j=(i+1)%8;
        auto value=[&](int k){return basic[k+i]*(1-t)+basic[k+j]*t;};
        h=std::fmod(h+360+value(8)*30,360.f);
        float l=(high+low)*.5f,s=d/(1-std::abs(2*l-1));
        const float lum=value(24);l=unit(l+lum*(lum>0?1-l:l)*s*.65f);
        float c=(1-std::abs(2*l-1))*unit(s*(1+value(16)));
        float x=c*(1-std::abs(std::fmod(h/60,2.f)-1)),m=l-c/2;
        switch((int)(h/60)){
            case 0:r=c;g=x;b=0;break;case 1:r=x;g=c;b=0;break;
            case 2:r=0;g=c;b=x;break;case 3:r=0;g=x;b=c;break;
            case 4:r=x;g=0;b=c;break;default:r=c;g=0;b=x;break;
        }
        r+=m;g+=m;b+=m;
    }
    void grade(float& r,float& g,float& b)const{
        float y=.2126f*r+.7152f*g+.0722f*b;
        float shape=4*y*(1-y);
        float delta=(y-.5f)*basic[1]*.7f+shape*(basic[3]*(1-y)*(1-y)+basic[2]*y*y)*.44f
                   +basic[4]*y*y*y*.23f+basic[5]*(1-y)*(1-y)*(1-y)*.2f;
        float sat=1+basic[6]+basic[7]*(1-(std::max({r,g,b})-std::min({r,g,b})))*.65f;
        r=unit(y+delta+(r-y)*sat);g=unit(y+delta+(g-y)*sat);b=unit(y+delta+(b-y)*sat);
        if(mix)colors(r,g,b);
        if(toning){
            float l=.2126f*r+.7152f*g+.0722f*b;
            float pivot=unit(l+basic[44]*.003f),blend=basic[45]*.01f;
            float shadow=(1-pivot)*(1-pivot),high=pivot*pivot;
            float sh=shadow*(1-blend)+blend*(1-pivot),hi=high*(1-blend)+blend*pivot;
            float mid=1-std::abs(2*pivot-1),strength=4*l*(1-l);
            float* channels[]={&r,&g,&b};
            for(int c=0;c<3;c++)*channels[c]=unit(*channels[c]+strength*(sh*tint[0][c]+mid*tint[1][c]+hi*tint[2][c]+tint[3][c]));
        }
        pointCurves(r,g,b);
        // At this stage both preview and RAW recipes are encoded sRGB.
        // Compose once at bake time, never as another per-frame pass.
        if(profile.data)profile.grade(r,g,b,profileEdge);
    }
};
float grain(int x,int y){
    unsigned v=(unsigned)x*0x85ebca6bu + (unsigned)y*0x9e3779b9u;
    v=(v^(v>>16))*0x7feb352du;v=(v^(v>>15))*0x846ca68bu;
    return ((v^(v>>16))&65535)/32767.5f-1.f;
}
struct Finish {
    float vignette,inner,feather,amount,cell,roughness;
    Finish(const float* p):vignette(p[0]/100),inner(.03f+.8f*p[1]/100),feather(.05f+.94f*p[2]/100),
        amount(p[3]*.001f),cell(1+p[4]*.047f),roughness(p[5]*.009f){}
    void apply(float& r,float& g,float& b,int x,int y,int w,int h)const{
        if(vignette){
            float u=(x+.5f)*2/w-1,v=(y+.5f)*2/h-1;
            float t=unit(((u*u+v*v)*.5f-inner)/(feather*(1-inner)));
            float gain=1+vignette*t*t*(3-2*t)*.85f;r=unit(r*gain);g=unit(g*gain);b=unit(b*gain);
        }
        if(amount){
            float fx=x/cell,fy=y/cell;int ix=(int)fx,iy=(int)fy;float tx=fx-ix,ty=fy-iy;
            float a=grain(ix,iy)*(1-tx)+grain(ix+1,iy)*tx;
            float btm=grain(ix,iy+1)*(1-tx)+grain(ix+1,iy+1)*tx;
            float noise=((a*(1-ty)+btm*ty)*(1-roughness)+grain(x+17,y+31)*roughness)*amount;
            float l=(r+g+b)/3;noise*=.3f+2.8f*l*(1-l);
            r=unit(r+noise);g=unit(g+noise);b=unit(b+noise);
        }
    }
};
struct Mapping {
    void* data;size_t size;
    Mapping(int fd,size_t n):data(mmap(nullptr,n,PROT_READ,MAP_PRIVATE,fd,0)),size(n){}
    ~Mapping(){if(data!=MAP_FAILED)munmap(data,size);}
};
exposure::Meter meterCamera(JNIEnv* env,jintArray pixels){
    exposure::Meter camera;
    if(!pixels)return camera;
    float linear[256];
    for(int i=0;i<256;i++)linear[i]=decodeSrgb(i/255.f);
    int length=env->GetArrayLength(pixels);
    jint row[512];
    for(int i=0;i<length;i+=512){
        int count=std::min(512,length-i);
        env->GetIntArrayRegion(pixels,i,count,row);
        for(int j=0;j<count;j++){
            unsigned p=row[j];
            camera.add(linear[p>>16&255],linear[p>>8&255],linear[p&255]);
        }
    }
    return camera;
}
}
extern "C" JNIEXPORT jfloatArray JNICALL Java_dev_local_fieldcamera_RawDeveloper_bake(JNIEnv* env,jclass,jfloatArray params,jfloatArray curves,jint n,jobject profile,jint edge){
    if(n<2||n>65||env->GetArrayLength(params)!=paramCount||env->GetArrayLength(curves)!=1024){fail(env,"Invalid preset table");return nullptr;}
    Recipe recipe(env,params,curves);
    if(!recipe.attach(env,profile,edge)){fail(env,"Invalid RGBTable buffer");return nullptr;}
    jfloatArray out=env->NewFloatArray(3*n*n*n);if(!out)return nullptr;
    float row[65*3],axis[65];
    for(int i=0;i<n;i++)axis[i]=unit(encode(decodeSrgb(i/(float)(n-1))*recipe.gain));
    for(int b=0;b<n;b++)for(int g=0;g<n;g++){
        for(int r=0;r<n;r++){float* p=row+3*r;p[0]=axis[r];p[1]=axis[g];p[2]=axis[b];recipe.grade(p[0],p[1],p[2]);}
        env->SetFloatArrayRegion(out,3*n*(b*n+g),3*n,row);
    }
    return out;
}
extern "C" JNIEXPORT void JNICALL Java_dev_local_fieldcamera_RawDeveloper_bakeRaw(JNIEnv* env,jclass,jobject buffer,jfloatArray params,jfloatArray curves,jobject profile,jint edge){
    auto dest=static_cast<unsigned char*>(env->GetDirectBufferAddress(buffer));
    if(!dest||env->GetDirectBufferCapacity(buffer)!=rawlook::bytes||env->GetArrayLength(params)!=paramCount||env->GetArrayLength(curves)!=1024){
        fail(env,"Invalid RAW look table");return;
    }
    Recipe recipe(env,params,curves);
    if(!recipe.attach(env,profile,edge)){fail(env,"Invalid RGBTable buffer");return;}
    rawlook::bake(dest,recipe,encode);
}
extern "C" JNIEXPORT jobject JNICALL Java_dev_local_fieldcamera_RawDeveloper_renderLinear(JNIEnv* env,jclass type,jint fd,jobject buffer,jfloat exposureEV,jfloatArray spatial,jfloatArray window,jint targetW,jint targetH,jlong budget,jintArray reference,jfloatArray report){
    rawlook::Table look{static_cast<const unsigned char*>(env->GetDirectBufferAddress(buffer))};
    if(!look.data || env->GetDirectBufferCapacity(buffer)!=rawlook::bytes || !std::isfinite(exposureEV) ||
       targetW<1||targetH<1||env->GetArrayLength(window)<4||env->GetArrayLength(spatial)!=6||
       (report && env->GetArrayLength(report)<2))return fail(env,"Invalid RAW parameters");
    struct stat st{};
    if(fstat(fd,&st)||st.st_size<=0||st.st_size>1024LL*1024*1024)return fail(env,"Invalid DNG size");
    Mapping map(fd,st.st_size);if(map.data==MAP_FAILED)return fail(env,"Cannot map DNG");
    try{
        LibRaw raw;
        // LibRaw applies this DNG's camera matrix and white balance once,
        // before the shared look. imgdata.image is linear, not gamma encoded.
        auto& cfg=raw.imgdata.params;cfg.use_camera_matrix=1;cfg.use_camera_wb=1;cfg.no_auto_bright=1;
        cfg.output_color=1;cfg.output_bps=16;cfg.user_qual=3;cfg.user_flip=0;cfg.highlight=2;
        int err=raw.open_buffer(map.data,map.size);if(err)return fail(env,libraw_strerror(err));
        if(!raw.imgdata.idata.dng_version)return fail(env,"Expected Camera2 DNG");
        auto& size=raw.imgdata.sizes;
        if((int64_t)size.raw_width*size.raw_height*20>budget)return fail(env,"RAW 显影可用内存不足");
        if((err=raw.unpack()) || (err=raw.dcraw_process()))return fail(env,libraw_strerror(err));
        int w=size.width,h=size.height;auto image=raw.imgdata.image;
        if(!image || w<2 || h<2 || raw.imgdata.idata.colors<3)return fail(env,"Unsupported DNG color layout");
        float box[4];env->GetFloatArrayRegion(window,0,4,box);
        int left=std::clamp((int)std::round(w*box[0]),0,w-1),top=std::clamp((int)std::round(h*box[1]),0,h-1);
        int cw=std::clamp((int)std::round(w*box[2])-left,1,w-left),ch=std::clamp((int)std::round(h*box[3])-top,1,h-top);
        float aspect=targetW/(float)targetH;
        if(cw>ch*aspect){int v=std::max(1,(int)std::round(ch*aspect));left+=(cw-v)/2;cw=v;}
        else{int v=std::max(1,(int)std::round(cw/aspect));top+=(ch-v)/2;ch=v;}
        int ow=std::min(targetW,cw),oh=std::min(targetH,ch);
        auto make=env->GetStaticMethodID(type,"bitmap","(II)Landroid/graphics/Bitmap;");
        jobject dest=env->CallStaticObjectMethod(type,make,ow,oh);if(!dest||env->ExceptionCheck())return nullptr;
        exposure::Meter scene;
        int dx=(cw+255)/256,dy=(ch+255)/256;
        for(int y=top+dy/2;y<top+ch;y+=dy)for(int x=left+dx/2;x<left+cw;x+=dx){
            const auto& px=image[(size_t)y*w+x];
            scene.add(px[0]/65535.f,px[1]/65535.f,px[2]/65535.f);
        }
        const auto& color=raw.imgdata.color;
        float wb=std::min({color.pre_mul[0],color.pre_mul[1],color.pre_mul[2]});
        auto base=exposure::estimate(scene,meterCamera(env,reference),wb,color.dng_levels.baseline_exposure);
        if(report){
            bool embedded=color.cmatrix[0][0]>.125f &&
                !std::memcmp(color.rgb_cam,color.cmatrix,sizeof(color.rgb_cam));
            float values[]={std::log2(base.gain),base.matched?1.f:0.f,embedded?1.f:0.f};
            env->SetFloatArrayRegion(report,0,std::min(3,env->GetArrayLength(report)),values);
        }
        float finishSettings[6];env->GetFloatArrayRegion(spatial,0,6,finishSettings);
        Finish finish(finishSettings);
        auto transfer=std::make_unique<float[]>(65536);
        rawlook::transfer(transfer.get(),base.gain*std::exp2(exposureEV));
        AndroidBitmapInfo info{};void* bytes=nullptr;
        if(AndroidBitmap_getInfo(env,dest,&info)<0||AndroidBitmap_lockPixels(env,dest,&bytes)<0)return fail(env,"Cannot access output bitmap");
        for(int y=0;y<oh;y++){
            auto line=(unsigned char*)bytes+y*info.stride;
            auto writePixel=[&](int red,int green,int blue,int x){
                float r=transfer[red],g=transfer[green],b=transfer[blue];
                look.grade(r,g,b);
                finish.apply(r,g,b,x,y,ow,oh);
                *line++=(unsigned char)(255*r+.5f);*line++=(unsigned char)(255*g+.5f);
                *line++=(unsigned char)(255*b+.5f);*line++=255;
            };
            if(cw==ow && ch==oh){
                const auto* row=image+(size_t)(top+y)*w+left;
                for(int x=0;x<ow;x++)writePixel(row[x][0],row[x][1],row[x][2],x);
                continue;
            }
            int y0=top+(int64_t)y*ch/oh,y1=top+(int64_t)(y+1)*ch/oh;
            for(int x=0;x<ow;x++){
                int x0=left+(int64_t)x*cw/ow,x1=left+(int64_t)(x+1)*cw/ow;
                unsigned long long sum[3]={};int count=(x1-x0)*(y1-y0);
                for(int sy=y0;sy<y1;sy++)for(int sx=x0;sx<x1;sx++){
                    const auto& px=image[(size_t)sy*w+sx];for(int c=0;c<3;c++)sum[c]+=px[c];
                }
                writePixel(sum[0]/count,sum[1]/count,sum[2]/count,x);
            }
        }
        AndroidBitmap_unlockPixels(env,dest);return dest;
    }catch(const std::bad_alloc&){return fail(env,"RAW 显影可用内存不足");}
    catch(...){return fail(env,"RAW decoder error");}
}

// Editor and proof sheet only. Live preview keeps the original single-pass LUT shader.
extern "C" JNIEXPORT void JNICALL Java_dev_local_fieldcamera_RawDeveloper_finishProof(JNIEnv* env,jclass,jobject image,jfloatArray settings){
    AndroidBitmapInfo info{};void* bytes=nullptr;
    if(env->GetArrayLength(settings)!=6 || AndroidBitmap_getInfo(env,image,&info)<0 ||
       info.format!=ANDROID_BITMAP_FORMAT_RGBA_8888 || AndroidBitmap_lockPixels(env,image,&bytes)<0){
        fail(env,"Invalid XMP proof image");return;
    }
    float values[6];env->GetFloatArrayRegion(settings,0,6,values);Finish finish(values);
    for(uint32_t y=0;y<info.height;y++){
        auto px=static_cast<unsigned char*>(bytes)+y*info.stride;
        for(uint32_t x=0;x<info.width;x++,px+=4){
            float r=px[0]/255.f,g=px[1]/255.f,b=px[2]/255.f;
            finish.apply(r,g,b,x,y,info.width,info.height);
            px[0]=static_cast<unsigned char>(255*r+.5f);
            px[1]=static_cast<unsigned char>(255*g+.5f);
            px[2]=static_cast<unsigned char>(255*b+.5f);
        }
    }
    AndroidBitmap_unlockPixels(env,image);
}
