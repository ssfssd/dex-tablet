package dev.dextablet;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.usb.UsbDevice;
import android.util.Base64;
import dev.dextablet.core.DisplayProfile;
import dev.dextablet.core.GameProfiles;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

final class DeviceProfile {
    int quality, mode, width=1920,height=1080,dpi=150,fps=60,mbps=12;
    boolean audio=true,hid=true,lowLatency=true,reconnect=false,stats=false,game=false;
    boolean quick,adaptive,resize=true,customResize;
    GameProfiles games=new GameProfiles();
    static final int[] RATES={30,60,90,120};
    static String key(UsbDevice device){
        try {
            String serial=device.getSerialNumber();
            if(serial==null||serial.isEmpty())return null;
            byte[] data=(device.getVendorId()+":"+serial).getBytes(StandardCharsets.UTF_8);
            return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(data),Base64.NO_WRAP|Base64.URL_SAFE);
        } catch(Exception ignored){return null;}
    }
    static DeviceProfile load(Context context,String key){
        if(key==null)return null;
        SharedPreferences p=context.getSharedPreferences("phone-"+key,Context.MODE_PRIVATE);
        if(!p.contains("quality"))return null;
        DeviceProfile a=new DeviceProfile();
        a.quality=p.getInt("quality",0);a.mode=p.getInt("mode",0);
        a.width=p.getInt("width",a.width);a.height=p.getInt("height",a.height);
        a.dpi=p.getInt("dpi",a.dpi);a.fps=p.getInt("fps",a.fps);a.mbps=p.getInt("mbps",a.mbps);
        a.audio=p.getBoolean("audio",true);a.hid=p.getBoolean("hid",true);
        a.lowLatency=p.getBoolean("low",true);a.reconnect=p.getBoolean("reconnect",false);
        a.stats=p.getBoolean("stats",false);a.game=p.getBoolean("game",false);
        a.quick=p.getBoolean("quick",false);a.adaptive=p.getBoolean("adaptive",false);
        a.resize=p.getBoolean("resize",true);a.customResize=p.getBoolean("customResize",false);
        a.games=GameProfiles.read(p.getString("gameProfiles",null),p.getStringSet("mapping",Collections.emptySet()),
                p.getBoolean("mouse",true));
        return a;
    }
    void save(Context context,String key){
        if(key==null)return;
        context.getSharedPreferences("phone-"+key,Context.MODE_PRIVATE).edit()
            .putInt("quality",quality).putInt("mode",mode).putInt("width",width).putInt("height",height)
            .putInt("dpi",dpi).putInt("fps",fps).putInt("mbps",mbps).putBoolean("audio",audio)
            .putBoolean("hid",hid).putBoolean("low",lowLatency).putBoolean("reconnect",reconnect)
            .putBoolean("stats",stats).putBoolean("game",game).putBoolean("quick",quick)
            .putBoolean("adaptive",adaptive).putBoolean("resize",resize).putBoolean("customResize",customResize)
            .putString("gameProfiles",games.encode()).remove("mapping").remove("mouse").apply();
    }
    DexSession.Config config(int viewWidth,int viewHeight,TabletCapabilities capabilities){
        DisplayProfile display=quality==3?DisplayProfile.custom(width,height,dpi,fps,mbps,capabilities)
            :DisplayProfile.choose(viewWidth,viewHeight,quality,capabilities);
        DexSession.Config config=new DexSession.Config();
        config.width=display.width;config.height=display.height;config.dpi=display.dpi;
        config.fps=display.fps;config.bitRate=display.bitRate;config.decoder=display.decoder;
        config.overlay=mode==1;config.audio=audio;config.hid=hid;config.lowLatency=lowLatency||quality==DisplayProfile.GAME;
        config.flex=resize&&!config.overlay&&(quality!=DisplayProfile.CUSTOM||customResize);
        config.edgeLimit=quality==DisplayProfile.CUSTOM?Math.max(width,height)
                :quality==DisplayProfile.SHARP?2560:quality==DisplayProfile.LIGHT?1280:1920;
        return config;
    }
}
