package dev.local.fieldcamera;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Random;
public final class CubeCheck {
 static Cube parse(String s)throws Exception{return Cube.parse(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)));}
 public static void main(String[] ignored)throws Exception{
  StringBuilder both=new StringBuilder("\ufeffTITLE \"permute\"\nLUT_3D_SIZE 2\n");
  for(int b=0;b<=1;b++)for(int g=0;g<=1;g++)for(int r=0;r<=1;r++)
   both.append(g+" "+b+" "+r+" # red-fast\n");
  Cube c=parse(both.toString());Random rand=new Random(19);int[] in=new int[30000],before=new int[in.length];
  for(int i=0;i<in.length;i++)in[i]=before[i]=rand.nextInt(1<<24);
  c.apply(in,in.length);
  for(int i=0;i<in.length;i++){int p=before[i];int target=0xff000000|((p&65535)<<8)|(p>>>16);
   if(in[i]!=target)throw new AssertionError(i);}
  Cube curve=parse("LUT_1D_SIZE 2\nDOMAIN_MIN .25 .25 .25\nDOMAIN_MAX .75 .75 .75\n1 1 1\n0 0 0\n");
  int[] x={0,0xffffff};curve.apply(x,2);
  if(x[0]!=0xffffffff||x[1]!=0xff000000)throw new AssertionError();
  String combined=both.toString().replace("LUT_3D_SIZE 2\n","LUT_1D_SIZE 2\nLUT_3D_SIZE 2\n1 1 1\n0 0 0\n");
  int[] y={0x00ff00};parse(combined).apply(y,1);if(y[0]!=0xff00ffff)throw new AssertionError(Integer.toHexString(y[0]));
  for(String bad:new String[]{"","LUT_3D_SIZE 33\n1 1 1","LUT_1D_SIZE 2\n0 NaN 0\n0 1 0","LUT_3D_SIZE 200"}){
   try{parse(bad);throw new AssertionError("accepted invalid file");}catch(IOException expected){}}
  System.out.println("LUT tests OK: 30,000 channel permutations, domain clipping, 1D+3D, malformed files.");
 }
}
