package dev.dextablet;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.usb.UsbDevice;
import android.util.Base64;
import dev.dextablet.core.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

final class DeviceProfile {
    int quality, mode, width=1920,height=1080,mirrorEdge=1920,dpi=150,fps=60,mbps=12;
    boolean audio=true,hid=true,lowLatency=true,reconnect=false,stats=false,game=false;
    boolean quick,adaptive,resize=true,customResize;
    int floor=1280,opacity=75,controlX=10000,controlY=0;
    boolean hevc,background,controller,clipSync,showMap,autoProfile=true,autoMeasure=true,hideControl=true;
    String startup="";
    ToolLayout[] pinned=ToolLayout.defaults();
    final Set<String> favorites=new TreeSet<>();
    Hotkeys shortcuts=new Hotkeys();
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
    static boolean exists(Context context,String key){
        return key!=null&&context.getSharedPreferences("phone-"+key,Context.MODE_PRIVATE).contains("quality");
    }
    static DeviceProfile load(Context context,String key){
        if(key==null)return null;
        SharedPreferences p=context.getSharedPreferences("phone-"+key,Context.MODE_PRIVATE);
        if(!p.contains("quality"))return null;
        DeviceProfile a=new DeviceProfile();
        a.quality=p.getInt("quality",0);a.mode=p.getInt("mode",0);
        a.width=p.getInt("width",a.width);a.height=p.getInt("height",a.height);
        a.mirrorEdge=p.getInt("mirrorEdge",Math.max(a.width,a.height));
        a.dpi=p.getInt("dpi",a.dpi);a.fps=p.getInt("fps",a.fps);a.mbps=p.getInt("mbps",a.mbps);
        a.audio=p.getBoolean("audio",true);a.hid=p.getBoolean("hid",true);
        a.lowLatency=p.getBoolean("low",true);a.reconnect=p.getBoolean("reconnect",false);
        a.stats=p.getBoolean("stats",false);a.game=p.getBoolean("game",false);
        a.quick=p.getBoolean("quick",false);a.adaptive=p.getBoolean("adaptive",false);
        a.resize=p.getBoolean("resize",true);a.customResize=p.getBoolean("customResize",false);
        a.games=GameProfiles.read(p.getString("gameProfiles",null),p.getStringSet("mapping",Collections.emptySet()),
                p.getBoolean("mouse",true));
        a.floor=p.getInt("floor",1280);a.opacity=Math.max(40,p.getInt("opacity",75));
        a.pinned=ToolLayout.read(p.getString("tools",null));
        a.controlX=p.getInt("controlX",10000);a.controlY=p.getInt("controlY",0);
        a.hevc=p.getBoolean("hevc",false);a.background=p.getBoolean("background",false);
        a.controller=p.getBoolean("controller",false);a.clipSync=p.getBoolean("sync",false);
        a.showMap=p.getBoolean("showMap",false);a.autoProfile=p.getBoolean("autoProfile",true);
        a.autoMeasure=p.getBoolean("autoMeasure",true);a.hideControl=p.getBoolean("hideControl",true);
        a.startup=p.getString("startup","");
        a.favorites.addAll(p.getStringSet("favorites",Collections.emptySet()));
        a.shortcuts=Hotkeys.read(p.getString("hotkeys",null));
        a.shortcuts.protectLegacy(a.games.mappedKeys());
        return a;
    }
    void retainPersonalSettings(DeviceProfile saved){
        games=saved.games;game=saved.game;shortcuts=saved.shortcuts;
        startup=saved.startup;favorites.clear();favorites.addAll(saved.favorites);
        controlX=saved.controlX;controlY=saved.controlY;pinned=saved.pinned.clone();
        showMap=saved.showMap;
    }
    void save(Context context,String key){
        if(key!=null)write(context,key).apply();
    }
    SharedPreferences.Editor write(Context context,String key){
        return context.getSharedPreferences("phone-"+key,Context.MODE_PRIVATE).edit()
            .putInt("quality",quality).putInt("mode",mode).putInt("width",width).putInt("height",height)
            .putInt("mirrorEdge",mirrorEdge).putInt("dpi",dpi).putInt("fps",fps).putInt("mbps",mbps).putBoolean("audio",audio)
            .putBoolean("hid",hid).putBoolean("low",lowLatency).putBoolean("reconnect",reconnect)
            .putBoolean("stats",stats).putBoolean("game",game).putBoolean("quick",quick)
            .putBoolean("adaptive",adaptive).putBoolean("resize",resize).putBoolean("customResize",customResize)
            .putInt("floor",floor).putInt("opacity",opacity).putInt("controlX",controlX).putInt("controlY",controlY)
            .putBoolean("hevc",hevc).putBoolean("background",background).putBoolean("controller",controller)
            .putBoolean("sync",clipSync).putBoolean("showMap",showMap).putBoolean("autoProfile",autoProfile)
            .putBoolean("autoMeasure",autoMeasure).putBoolean("hideControl",hideControl).putString("startup",startup).putString("tools",ToolLayout.encode(pinned))
            .putStringSet("favorites",new HashSet<>(favorites)).putString("hotkeys",shortcuts.encode())
            .putString("gameProfiles",games.encode()).remove("mapping").remove("mouse");
    }
    DexSession.Config config(int viewWidth,int viewHeight,TabletCapabilities capabilities){
        return config(viewWidth,viewHeight,capabilities,120,hevc);
    }
    DexSession.Config config(int viewWidth,int viewHeight,TabletCapabilities capabilities,int refresh,boolean preferHevc){
        boolean h265=preferHevc&&capabilities.hevcAvailable();
        DisplayProfile.DecoderSupport support=capabilities.codec(h265);
        DisplayProfile display;
        try{
            if(quality!=DisplayProfile.CUSTOM)display=DisplayProfile.choose(viewWidth,viewHeight,quality,support,floor,refresh);
            else if(mode==2)display=DisplayProfile.mirror(mirrorEdge,fps,mbps,support);
            else display=DisplayProfile.custom(width,height,dpi,fps,mbps,support);
        }catch(IllegalArgumentException e){
            if(h265)return config(viewWidth,viewHeight,capabilities,refresh,false);
            throw e;
        }
        DexSession.Config config=new DexSession.Config();
        config.hevc=h265;config.mirror=mode==2;config.controller=controller;
        config.width=display.width;config.height=display.height;config.dpi=display.dpi;
        config.fps=display.fps;config.bitRate=display.bitRate;config.decoder=display.decoder;
        config.overlay=mode==1;config.audio=audio;config.hid=hid;config.lowLatency=lowLatency;
        config.flex=resize&&mode==0&&(quality!=DisplayProfile.CUSTOM||customResize);
        config.edgeLimit=quality==DisplayProfile.CUSTOM?Math.max(display.width,display.height)
                :quality==DisplayProfile.SHARP?2560:quality==DisplayProfile.LIGHT?1280:1920;
        return config;
    }
}
