package dev.dextablet;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import dev.dextablet.core.DisplayProfile;
import java.util.*;

/** Read the receiving tablet's advertised decoding capabilities; no model whitelist. */
public final class TabletCapabilities implements DisplayProfile.DecoderSupport {
    private static final class Decoder {
        final String name;
        final MediaCodecInfo.VideoCapabilities video;
        final boolean hardware;
        Decoder(MediaCodecInfo info,MediaCodecInfo.VideoCapabilities video){
            name=info.getName();this.video=video;
            hardware=android.os.Build.VERSION.SDK_INT>=29&&info.isHardwareAccelerated();
        }
    }
    private final List<Decoder> decoders=new ArrayList<>();
    private final List<Decoder> hevc=new ArrayList<>();
    public TabletCapabilities(){
        try {
            for(MediaCodecInfo info:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if(info.isEncoder())continue;
                for(String type:info.getSupportedTypes())if(type.equalsIgnoreCase("video/avc")||type.equalsIgnoreCase("video/hevc")) {
                    try{(type.equalsIgnoreCase("video/hevc")?hevc:decoders).add(new Decoder(info,info.getCapabilitiesForType(type).getVideoCapabilities()));}
                    catch(RuntimeException ignored){}
                }
            }
        }catch(RuntimeException ignored){}
        decoders.sort(Comparator.comparing(d->!d.hardware));
        hevc.sort(Comparator.comparing(d->!d.hardware));
    }
    public boolean available(){return !decoders.isEmpty();}
    public boolean hevcAvailable(){return !hevc.isEmpty();}
    public DisplayProfile.DecoderSupport codec(boolean h265){
        return h265?(w,h,f)->find(hevc,w,h,f):this;
    }
    @Override public String decoder(int width,int height,int fps){return find(decoders,width,height,fps);}
    private String find(List<Decoder> list,int width,int height,int fps){
        for(Decoder d:list)try{
            if(d.video!=null&&d.video.areSizeAndRateSupported(width,height,fps))return d.name;
        }catch(RuntimeException ignored){}
        return null;
    }
}
