package dev.dextablet;

import android.media.*;
import android.view.Surface;
import dev.dextablet.core.*;
import java.io.*;
import java.nio.ByteBuffer;

public final class MediaReceiver implements Closeable {
    public interface Listener {
        void size(int width,int height);
        void firstFrame();
        void warning(String text);
        void failed(Exception error);
    }
    private volatile boolean closed;
    private volatile boolean renderVideo=true;
    private volatile float volume=1f;
    private volatile AudioTrack audio;
    private final Listener listener;
    private final String decoderName;
    private final boolean lowLatency;
    private final SessionStats stats;
    public MediaReceiver(String decoderName,boolean lowLatency,SessionStats stats,Listener listener) {
        this.decoderName=decoderName;this.lowLatency=lowLatency;this.stats=stats;this.listener=listener;
    }
    public void startVideo(InputStream stream,Surface surface) {
        Thread worker=new Thread(()->video(stream,surface),"dex-video"); worker.setDaemon(true); worker.start();
    }
    private void video(InputStream stream,Surface surface) {
        Decoder decoder=null;
        try {
            int codec=ScrcpyWire.codec(stream);
            if(codec!=ScrcpyWire.H264&&codec!=ScrcpyWire.H265)throw new IOException("지원하지 않는 영상 형식");
            String mime=codec==ScrcpyWire.H265?"video/hevc":"video/avc";
            while(!closed) {
                ScrcpyWire.Frame frame=ScrcpyWire.frame(stream);
                if(frame.session) {
                    if(decoder!=null) { decoder.close();decoder=null; }
                    stats.resetDecoder();
                    decoder=new Decoder(surface,frame.width,frame.height,mime);
                    listener.size(frame.width,frame.height); continue;
                }
                if(decoder==null) throw new IOException("영상 크기 정보가 없습니다");
                if(!frame.config)stats.frame(frame.data.length);
                decoder.queue(frame);
            }
        } catch(Exception e) { if(!closed) listener.failed(e); }
        finally { if(decoder!=null) decoder.close(); }
    }
    private final class Decoder implements Closeable {
        final MediaCodec codec;
        final Thread output;
        volatile boolean stopped;
        Decoder(Surface surface,int width,int height,String mime) throws IOException {
            MediaFormat format=MediaFormat.createVideoFormat(mime,width,height);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,8*1024*1024);
            codec=decoderName==null?MediaCodec.createDecoderByType(mime):MediaCodec.createByCodecName(decoderName);
            try {
                if(lowLatency&&android.os.Build.VERSION.SDK_INT>=30)try{
                    if(codec.getCodecInfo().getCapabilitiesForType(mime).isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency))
                        format.setInteger(MediaFormat.KEY_LOW_LATENCY,1);
                }catch(RuntimeException ignored){}
                try{codec.configure(format,surface,null,0);}
                catch(IllegalArgumentException|MediaCodec.CodecException error){
                    if(android.os.Build.VERSION.SDK_INT<30||!format.containsKey(MediaFormat.KEY_LOW_LATENCY))throw error;
                    codec.reset();format.removeKey(MediaFormat.KEY_LOW_LATENCY);
                    codec.configure(format,surface,null,0);
                    listener.warning("디코더가 저지연 옵션을 거절해 기본 디코딩을 사용합니다");
                }
                codec.setOnFrameRenderedListener(new MediaCodec.OnFrameRenderedListener() {
                    boolean delivered;
                    @Override public void onFrameRendered(MediaCodec mc,long pts,long ns) {
                        if(closed||stopped)return;
                        stats.presented(ns);
                        if(!delivered) { delivered=true; listener.firstFrame(); }
                    }
                },new android.os.Handler(android.os.Looper.getMainLooper()));
                codec.start();
            } catch(RuntimeException e) { codec.release(); throw e; }
            output=new Thread(()->{
                MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
                try {
                    while(!closed&&!stopped) {
                        int index=codec.dequeueOutputBuffer(info,10000);
                        if(index<0)continue;
                        stats.decoded(info.presentationTimeUs);
                        // Never discard compressed reference frames. Skip only decoded
                        // outputs when a newer image is already available.
                        for(int drain=0;lowLatency&&renderVideo&&drain<8;drain++) {
                            int newer=codec.dequeueOutputBuffer(info,0);
                            if(newer<0)break;
                            stats.decoded(info.presentationTimeUs);
                            codec.releaseOutputBuffer(index,false);
                            stats.skipped.incrementAndGet();
                            index=newer;
                        }
                        codec.releaseOutputBuffer(index,renderVideo);
                    }
                } catch(Exception e) { if(!closed&&!stopped) listener.failed(e); }
            },"dex-video-output"); output.setDaemon(true); output.start();
        }
        void queue(ScrcpyWire.Frame frame) throws IOException {
            while(!closed&&!stopped) {
                int index=codec.dequeueInputBuffer(10000); if(index<0) continue;
                ByteBuffer buffer=codec.getInputBuffer(index);
                if(buffer==null||buffer.capacity()<frame.data.length) throw new IOException("영상 프레임이 디코더 용량을 초과했습니다");
                buffer.clear(); buffer.put(frame.data);
                if(!frame.config)stats.submitted(frame.pts);
                codec.queueInputBuffer(index,0,frame.data.length,frame.pts,frame.config?MediaCodec.BUFFER_FLAG_CODEC_CONFIG:0); return;
            }
        }
        @Override public void close() {
            stopped=true;
            try { output.join(1000); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            try { codec.stop(); } catch(Exception ignored) { }
            codec.release();
        }
    }
    public void startAudio(InputStream stream) {
        Thread worker=new Thread(()->{
            AudioTrack track=null;
            try {
                int codec=ScrcpyWire.codec(stream);
                if(codec==0||codec==1) { listener.warning("휴대폰에서 소리 캡처를 허용하지 않았습니다. 화면은 계속 사용할 수 있습니다"); return; }
                if(codec!=ScrcpyWire.RAW) throw new IOException("지원하지 않는 오디오 형식");
                int minimum=AudioTrack.getMinBufferSize(48000,AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT);
                track=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                        .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                        .setBufferSizeInBytes(Math.max(minimum,19200)).setTransferMode(AudioTrack.MODE_STREAM).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
                audio=track; track.setVolume(volume); track.play();
                while(!closed) {
                    ScrcpyWire.Frame f=ScrcpyWire.frame(stream); if(f.session||f.config) continue;
                    if(f.data.length%4!=0) throw new IOException("오디오 패킷 오류");
                    int offset=0;
                    while(offset<f.data.length&&!closed) {
                        int n=track.write(f.data,offset,f.data.length-offset,AudioTrack.WRITE_BLOCKING);
                        if(n<=0) throw new IOException("태블릿 오디오 출력 실패"); offset+=n;
                    }
                }
            } catch(Exception e) {
                if(!closed) {
                    audio=null;
                    if(track!=null){try{track.release();}catch(Exception ignored){}track=null;}
                    listener.warning("소리 출력 중단 · 화면은 유지합니다: "+e.getMessage());
                    // Keep draining the audio socket. Closing it can stop the phone's server.
                    byte[] discard=new byte[16384];
                    try{while(!closed&&stream.read(discard)>=0){} }catch(IOException ignored){}
                }
            }
            finally { audio=null; if(track!=null) { try{track.stop();}catch(Exception ignored){} track.release(); } }
        },"dex-audio"); worker.setDaemon(true); worker.start();
    }
    public void mute(boolean mute) { volume=mute?0f:1f; AudioTrack a=audio; if(a!=null) try{a.setVolume(volume);}catch(Exception ignored){} }
    public void setVideoVisible(boolean visible){renderVideo=visible;}
    @Override public void close() { closed=true; AudioTrack a=audio; if(a!=null) try{a.pause();}catch(Exception ignored){} }
}
