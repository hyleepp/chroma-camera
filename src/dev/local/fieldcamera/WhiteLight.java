package dev.local.fieldcamera;

import static android.hardware.camera2.CaptureRequest.*;

/** Approximate illuminant landmarks, ordered by their position on the Kelvin scale. */
enum WhiteLight {
    BULB(3000,CONTROL_AWB_MODE_INCANDESCENT,R.drawable.wb_bulb,"白炽灯"),
    WARM_TUBE(3500,CONTROL_AWB_MODE_WARM_FLUORESCENT,R.drawable.wb_warm_tube,"暖荧光灯"),
    TUBE(4200,CONTROL_AWB_MODE_FLUORESCENT,R.drawable.wb_tube,"荧光灯"),
    SUN(5500,CONTROL_AWB_MODE_DAYLIGHT,R.drawable.wb_sun,"日光"),
    CLOUD(6500,CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,R.drawable.wb_cloud,"阴天"),
    SHADE(7500,CONTROL_AWB_MODE_SHADE,R.drawable.wb_shade,"阴影"),
    TWILIGHT(10000,CONTROL_AWB_MODE_TWILIGHT,R.drawable.wb_twilight,"暮光");
    final int k,mode,icon;
    final String label;
    WhiteLight(int k,int mode,int icon,String label){this.k=k;this.mode=mode;this.icon=icon;this.label=label;}
    static WhiteLight at(long k){for(WhiteLight light:values())if(light.k==k)return light;return null;}
    static WhiteLight mode(int mode){for(WhiteLight light:values())if(light.mode==mode)return light;return null;}
}
