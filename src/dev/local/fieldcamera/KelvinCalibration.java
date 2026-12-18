package dev.local.fieldcamera;

import android.graphics.ColorSpace;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.params.ColorSpaceTransform;
import android.hardware.camera2.params.RggbChannelVector;
import android.opengl.Matrix;
import android.util.Range;
import android.util.Rational;

/** Convert a requested illuminant to Camera2 gains and a sensor-to-linear-sRGB transform. */
final class KelvinCalibration {
    final Range<Integer> range;
    final boolean usable;
    RggbChannelVector gains;
    ColorSpaceTransform transform;
    private int cached;
    private final float[] xyzToSensor;
    private final float[] sensorToXyz=new float[16];
    private static final float[] BRADFORD=matrix4(new float[]{.8951f,-.7502f,.0389f,.2664f,1.7135f,-.0685f,-.1614f,.0367f,1.0296f});
    private static final float[] D65_CONE=vector(BRADFORD,new float[]{.95047f,1,1.08883f});
    private final float[] xyzToRgb=matrix4(((ColorSpace.Rgb)ColorSpace.get(ColorSpace.Named.SRGB)).getInverseTransform());

    static KelvinCalibration from(CameraCharacteristics c){
        ColorSpaceTransform color=c.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1);
        if(color==null)return null;
        float[] sensor=matrix4(elements(color));
        ColorSpaceTransform calibration=c.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1);
        if(calibration!=null)sensor=multiply(matrix4(elements(calibration)),sensor);
        KelvinCalibration profile=new KelvinCalibration(sensor);
        return profile.usable?profile:null;
    }
    private KelvinCalibration(float[] matrix){
        xyzToSensor=matrix;
        boolean valid=Matrix.invertM(sensorToXyz,0,xyzToSensor,0) && set(5500);
        int lo=5500,hi=5500;
        if(valid){
            while(lo>2000 && positiveWhite(lo-100))lo-=100;
            while(hi<10000 && positiveWhite(hi+100))hi+=100;
        }
        range=new Range<>(lo,hi);usable=lo<hi;
    }
    private static float[] elements(ColorSpaceTransform matrix){
        float[] values=new float[9];
        for(int col=0;col<3;col++)for(int row=0;row<3;row++)values[col*3+row]=matrix.getElement(col,row).floatValue();
        return values;
    }
    private static float[] matrix4(float[] values){
        float[] m=new float[16];m[15]=1;
        for(int col=0;col<3;col++)System.arraycopy(values,col*3,m,col*4,3);
        return m;
    }
    private static float[] multiply(float[] a,float[] b){
        float[] result=new float[16];Matrix.multiplyMM(result,0,a,0,b,0);return result;
    }
    private static float[] vector(float[] matrix,float[] xyz){
        float[] rgb=new float[4];
        Matrix.multiplyMV(rgb,0,matrix,0,new float[]{xyz[0],xyz[1],xyz[2],0},0);
        return rgb;
    }
    /** Planckian-locus xy approximation for the manual 2000–10000 K range, normalized to Y=1. */
    private static float[] whiteXyz(int k){
        double t=1000.0/k;
        double x=k<=4000?((-.2661239*t-.2343589)*t+.8776956)*t+.179910:
                ((-3.0258469*t+2.1070379)*t+.2226347)*t+.240390;
        double y=k<=2222?((-1.1063814*x-1.34811020)*x+2.18555832)*x-.20219683:
                k<=4000?((-.9549476*x-1.37418593)*x+2.09137015)*x-.16748867:
                        ((3.0817580*x-5.87338670)*x+3.75112997)*x-.37001483;
        return new float[]{(float)(x/y),1,(float)((1-x-y)/y)};
    }
    private static boolean valid(float[] rgb){
        for(int i=0;i<3;i++)if(!Float.isFinite(rgb[i]) || rgb[i]<=.001f)return false;
        return true;
    }
    private boolean positiveWhite(int k){return valid(vector(xyzToSensor,whiteXyz(k)));}
    boolean set(int k){
        if(cached==k && gains!=null)return true;
        float[] xyz=whiteXyz(k),rgb=vector(xyzToSensor,xyz);
        if(!valid(rgb))return false;
        float peak=Math.max(rgb[0],Math.max(rgb[1],rgb[2]));
        // The gains neutralize this sensor's white. Undo their relative scaling in the
        // color matrix before adapting the requested illuminant to the sRGB white point.
        float[] srcCone=vector(BRADFORD,xyz),inverse=new float[16],scaled=BRADFORD.clone();
        Matrix.invertM(inverse,0,BRADFORD,0);
        for(int row=0;row<3;row++)for(int col=0;col<3;col++)scaled[col*4+row]*=D65_CONE[row]/srcCone[row];
        float[] adaptation=multiply(inverse,scaled);
        float[] out=multiply(xyzToRgb,multiply(adaptation,sensorToXyz));
        Rational[] entries=new Rational[9];
        for(int row=0;row<3;row++)for(int col=0;col<3;col++){
            float v=out[col*4+row]*rgb[col];
            if(!Float.isFinite(v)||Math.abs(v)>128)return false;
            entries[row*3+col]=new Rational(Math.round(v*65536),65536);
        }
        gains=new RggbChannelVector(peak/rgb[0],peak/rgb[1],peak/rgb[1],peak/rgb[2]);
        transform=new ColorSpaceTransform(entries);cached=k;return true;
    }
}
