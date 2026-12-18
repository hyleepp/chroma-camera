#pragma once
#include <algorithm>
#include <cmath>
#include <cstring>
#include "base_exposure.h"

// Contract with RawLookCache: 65^3 red-fastest float4 nodes, native endian.
// The per-frame 1D transform handles WB-normalized exposure (including XMP EV)
// and highlight roll-off. Its output is bounded and log-spaced so shadows
// don't have to share a single, large linear cell.
namespace rawlook {
constexpr int edge=65;
using Node=float __attribute__((ext_vector_type(4)));
constexpr size_t bytes=edge*edge*edge*sizeof(Node);
constexpr float depth=63.f;
inline float shape(float linear){
    return std::log1p(depth*linear)/std::log1p(depth);
}
inline float unshape(float u){
    return std::expm1(u*std::log1p(depth))/depth;
}
inline void transfer(float* out,float gain){
    for(int i=0;i<65536;i++)out[i]=shape(exposure::shoulder(gain*i/65535.f));
}

// Native direct buffers can have unaligned start addresses.
struct Table {
    const unsigned char* data;
    Node get(int index)const{
        Node v;
        std::memcpy(&v,data+sizeof(v)*index,sizeof(v));
        return v;
    }
    // Tetrahedral interpolation. The four nodes follow the three axes
    // ordered by descending fractional position within the cell.
    void grade(float& r,float& g,float& b,int n=edge)const{
        float x=r*(n-1),y=g*(n-1),z=b*(n-1);
        int i=std::min(int(x),n-2),j=std::min(int(y),n-2),k=std::min(int(z),n-2);
        x-=i;y-=j;z-=k;
        const int R=1,G=n,B=n*n;
        int base=i+G*j+B*k,v,w;
        float hi,mid,lo;
        if(x>=y){
            if(y>=z){v=R;w=R+G;hi=x;mid=y;lo=z;}
            else if(x>=z){v=R;w=R+B;hi=x;mid=z;lo=y;}
            else{v=B;w=R+B;hi=z;mid=x;lo=y;}
        }else if(x>=z){v=G;w=G+R;hi=y;mid=x;lo=z;}
        else if(y>=z){v=G;w=G+B;hi=y;mid=z;lo=x;}
        else{v=B;w=B+G;hi=z;mid=y;lo=x;}
        Node p=get(base)*(1-hi)+get(base+v)*(hi-mid)+get(base+w)*(mid-lo)+get(base+R+G+B)*lo;
        r=p[0];g=p[1];b=p[2];
    }
};

// Input is always the same log encoding of linear sRGB. Lens calibration,
// meter, exposure and spatial effects do not belong in this shared table.
template<class Recipe,class Encode>
void bake(unsigned char* dest,const Recipe& recipe,Encode encode){
    float axis[edge];
    for(int i=0;i<edge;i++)axis[i]=std::clamp(encode(unshape(float(i)/(edge-1))),0.f,1.f);
    for(int b=0;b<edge;b++)for(int g=0;g<edge;g++)for(int r=0;r<edge;r++){
        float red=axis[r],green=axis[g],blue=axis[b];
        recipe.grade(red,green,blue);
        Node v={red,green,blue,0};
        std::memcpy(dest,&v,sizeof(v));dest+=sizeof(v);
    }
}
}
