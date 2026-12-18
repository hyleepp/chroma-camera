#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>

namespace exposure {
// Both histograms are in linear sRGB, before the preset. Use the same crop in
// each stream, but do not assume pixel registration or the same orientation.
struct Meter {
    static constexpr int bins=4096;
    std::array<unsigned,bins> counts{};
    unsigned total=0;
    void add(float red,float green,float blue){
        float y=.2126f*red+.7152f*green+.0722f*blue;
        ++counts[std::clamp(int(y*(bins-1)+.5f),0,bins-1)];
        ++total;
    }
    float percentile(int percent)const{
        unsigned rank=(total*percent+99)/100;
        for(int i=0;i<bins;i++){
            if(counts[i]>=rank)return float(i)/(bins-1);
            rank-=counts[i];
        }
        return 0;
    }
};

// Unit slope at the knee. Retain gradation in the highlight headroom that
// LibRaw kept when normalizing by the largest white balance multiplier.
constexpr float knee=.65f;
inline float shoulder(float x){
    if(x<=knee)return x;
    constexpr float span=1-knee;
    return 1-span*span/(span+x-knee);
}
inline float inverseShoulder(float y){
    return y<=knee?y:knee+(1-knee)*(y-knee)/(1-y);
}

struct Estimate { float gain; bool matched; };
inline Estimate estimate(const Meter& raw,const Meter& camera,float minWhiteBalance,float baseline){
    if(!std::isfinite(baseline)||std::abs(baseline)>8)baseline=0;
    // With highlight=2 LibRaw scales all channels down, even on a neutral
    // patch. Undo that common scale without changing the channel ratios.
    float wb=std::isfinite(minWhiteBalance)&&minWhiteBalance>0?
        std::clamp(1.f/minWhiteBalance,1.f,4.f):1.f;
    float base=wb*std::exp2(baseline);
    if(raw.total<64)return {base,false};
    if(camera.total>=64){
        // Ignore deep noise and clipped light sources. Median log ratios
        // limit the influence of local tone mapping, edges and motion.
        float stops[7];int n=0;
        for(int p:{15,25,35,50,65,80,90}){
            float a=raw.percentile(p),b=camera.percentile(p);
            if(a<.002f||b<.001f||a>.93f||b>.9f)continue;
            stops[n++]=std::log2(inverseShoulder(b)/(a*base));
        }
        if(n>=2){
            std::sort(stops,stops+n);
            float median=.5f*(stops[(n-1)/2]+stops[n/2]);
            return {base*std::exp2(std::clamp(median,-2.f,2.f)),true};
        }
        // A black or clipped reference is not a request to auto-expose.
        return {base,false};
    }
    // Standalone DNG or unreadable companion. Preserve a nonzero calibration
    // from the DNG. Otherwise allow at most one additional stop for subdued
    // highlights, fading to zero in near-black scenes.
    if(std::abs(baseline)>.0001f)return {base,false};
    float white=raw.percentile(98)*base;
    float lift=std::clamp(.72f/std::max(white,.001f)-1,0.f,1.f);
    return {base*(1+lift*std::clamp((white-.06f)/.16f,0.f,1.f)),false};
}
}
