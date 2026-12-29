package dev.dextablet;

import android.content.Context;
import dev.dextablet.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Explicit profile schema only. No preferences outside the phone store or authentication material. */
final class SettingsBackup {
    private static final int MAX=16*1024*1024,MAX_DEVICES=64;
    private static final String ID="[A-Za-z0-9_-]{43}=";
    final Map<String,DeviceProfile> phones=new TreeMap<>();
    DeviceProfile current;
    private static void require(boolean valid){
        if(!valid)throw new IllegalArgumentException("설정 백업 형식이나 값이 올바르지 않습니다");
    }
    private static int number(JSONObject data,String name,int lo,int hi)throws JSONException{
        Object x=data.get(name);require(x instanceof Integer);int n=(int)x;require(n>=lo&&n<=hi);return n;
    }
    private static boolean flag(JSONObject data,String name)throws JSONException{
        Object x=data.get(name);require(x instanceof Boolean);return (boolean)x;
    }
    private static String string(JSONObject data,String name)throws JSONException{
        Object x=data.get(name);require(x instanceof String);return (String)x;
    }
    static JSONObject encode(DeviceProfile p)throws JSONException{
        JSONObject o=new JSONObject();
        o.put("quality",p.quality);o.put("mode",p.mode);o.put("width",p.width);
        o.put("mirrorEdge",p.mirrorEdge);
        o.put("height",p.height);o.put("dpi",p.dpi);o.put("fps",p.fps);
        o.put("mbps",p.mbps);o.put("floor",p.floor);o.put("opacity",p.opacity);
        o.put("controlX",p.controlX);o.put("controlY",p.controlY);o.put("audio",p.audio);
        o.put("hid",p.hid);o.put("lowLatency",p.lowLatency);o.put("reconnect",p.reconnect);
        o.put("stats",p.stats);o.put("game",p.game);o.put("quick",p.quick);
        o.put("adaptive",p.adaptive);o.put("resize",p.resize);o.put("customResize",p.customResize);
        o.put("hevc",p.hevc);o.put("background",p.background);o.put("controller",p.controller);
        o.put("clipSync",p.clipSync);o.put("showMap",p.showMap);o.put("autoProfile",p.autoProfile);
        o.put("autoMeasure",p.autoMeasure);o.put("hideControl",p.hideControl);o.put("startup",p.startup);
        o.put("tools",ToolLayout.encode(p.pinned));o.put("games",p.games.exportText());
        o.put("hotkeys",p.shortcuts.encode());o.put("favorites",new JSONArray(p.favorites));
        return o;
    }
    static DeviceProfile decode(JSONObject o)throws JSONException{
        DeviceProfile p=new DeviceProfile();
        p.quality=number(o,"quality",0,6);p.mode=number(o,"mode",0,2);
        p.width=number(o,"width",240,4096);p.height=number(o,"height",240,4096);
        p.dpi=number(o,"dpi",100,640);p.fps=number(o,"fps",30,120);
        p.mbps=number(o,"mbps",1,100);p.floor=number(o,"floor",960,1920);
        p.opacity=number(o,"opacity",40,100);p.controlX=number(o,"controlX",0,10000);
        p.controlY=number(o,"controlY",0,10000);
        p.mirrorEdge=number(o,"mirrorEdge",240,4096);require((p.mirrorEdge&1)==0);
        DisplayProfile.custom(p.width,p.height,p.dpi,p.fps,p.mbps,(w,h,f)->"checked");
        require(p.floor==960||p.floor==1280||p.floor==1600||p.floor==1920);
        p.audio=flag(o,"audio");p.hid=flag(o,"hid");
        p.lowLatency=flag(o,"lowLatency");p.reconnect=flag(o,"reconnect");
        p.stats=flag(o,"stats");p.game=flag(o,"game");
        p.quick=flag(o,"quick");p.adaptive=flag(o,"adaptive");
        p.resize=flag(o,"resize");p.customResize=flag(o,"customResize");
        p.hevc=flag(o,"hevc");p.background=flag(o,"background");
        p.controller=flag(o,"controller");p.clipSync=flag(o,"clipSync");
        p.showMap=flag(o,"showMap");p.autoProfile=flag(o,"autoProfile");
        p.autoMeasure=flag(o,"autoMeasure");p.hideControl=flag(o,"hideControl");
        p.startup=string(o,"startup");require(p.startup.isEmpty()||StreamOptions.packageName(p.startup));
        p.pinned=ToolLayout.parse(string(o,"tools"));
        p.games=GameProfiles.importText(string(o,"games"));
        String shortcuts=string(o,"hotkeys");require(shortcuts.length()<128);
        p.shortcuts=Hotkeys.read(shortcuts);require(shortcuts.equals(p.shortcuts.encode()));
        p.shortcuts.protectLegacy(p.games.mappedKeys());
        JSONArray favorites=o.getJSONArray("favorites");require(favorites.length()<=5000);
        for(int i=0;i<favorites.length();i++){
            String id=favorites.getString(i);require(StreamOptions.packageName(id)&&p.favorites.add(id));
        }
        return p;
    }
    static void export(Context context,JSONObject current,OutputStream out)throws IOException,JSONException{
        JSONObject profiles=new JSONObject();
        File dir=new File(context.getApplicationInfo().dataDir,"shared_prefs");
        String[] files=dir.list();
        if(files==null&&dir.exists())throw new IOException("저장한 기기 목록을 읽을 수 없습니다");
        if(files!=null)for(String path:files){
            if(!path.matches("phone-"+ID+"[.]xml"))continue;
            String key=path.substring(6,path.length()-4);
            DeviceProfile profile=DeviceProfile.load(context,key);
            if(profile!=null)profiles.put(key,encode(profile));
        }
        require(profiles.length()<=MAX_DEVICES);
        JSONObject root=new JSONObject().put("format","DeXTablet.Settings").put("version",1)
                .put("current",current).put("devices",profiles);
        byte[] bytes=root.toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>MAX)throw new IOException("전체 설정이 16 MB를 초과합니다");
        out.write(bytes);
    }
    static SettingsBackup read(InputStream source)throws IOException,JSONException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        byte[] block=new byte[8192];int count;
        while((count=source.read(block))!=-1){
            if(bytes.size()+count>MAX)throw new IOException("최대 16 MB까지 복원할 수 있습니다");
            bytes.write(block,0,count);
        }
        String data=bytes.toString("UTF-8");
        // Restrict nesting before parsing untrusted documents, including quoted brackets.
        int depth=0;char quote=0;boolean escaped=false;
        for(int i=0;i<data.length();i++){
            char ch=data.charAt(i);
            if(quote!=0){
                if(escaped)escaped=false;
                else if(ch=='\\')escaped=true;
                else if(ch==quote)quote=0;
            }else if(ch=='"')quote=ch;
            else if(ch=='{'||ch=='[')require(++depth<=8);
            else if(ch=='}'||ch==']')require(--depth>=0);
            else require(ch!='\''&&ch!='/'&&ch!='#');
        }
        require(depth==0&&quote==0);
        JSONTokener parser=new JSONTokener(data);JSONObject root=new JSONObject(parser);
        require(parser.nextClean()==0&&"DeXTablet.Settings".equals(string(root,"format")));
        number(root,"version",1,1);
        SettingsBackup backup=new SettingsBackup();
        backup.current=decode(root.getJSONObject("current"));
        JSONObject devices=root.getJSONObject("devices");require(devices.length()<=MAX_DEVICES);
        Iterator<String> keys=devices.keys();
        while(keys.hasNext()){
            String key=keys.next();require(key.matches(ID));
            backup.phones.put(key,decode(devices.getJSONObject(key)));
        }
        return backup;
    }
    String preview(Context context){
        int replace=0,games=0,favorites=0;
        for(Map.Entry<String,DeviceProfile> entry:phones.entrySet()){
            if(DeviceProfile.exists(context,entry.getKey()))replace++;
            games+=entry.getValue().games.names().length;favorites+=entry.getValue().favorites.size();
        }
        return "현재 시작 설정과 갤럭시 "+phones.size()+"대의 설정을 복원합니다.\n기존 "+replace+"대 교체 · 새 기기 "
                +(phones.size()-replace)+"대 추가\n게임 프로필 "+games+"개 · 즐겨찾기 "+favorites+"개\n\n"
                +"백업에 없는 기기는 유지합니다. 자동 연결, 앱 자동 실행, 클립보드 동기화도 복원되므로 직접 만든 백업만 사용하세요.";
    }
    void restore(Context context)throws IOException{
        Map<String,DeviceProfile> previous=new LinkedHashMap<>();
        try{
            for(Map.Entry<String,DeviceProfile> entry:phones.entrySet()){
                String key=entry.getKey();previous.put(key,DeviceProfile.load(context,key));
                if(!entry.getValue().write(context,key).commit())throw new IOException("설정 저장 실패");
            }
        }catch(Exception failure){
            boolean rolledBack=true;
            for(Map.Entry<String,DeviceProfile> entry:previous.entrySet()){
                String key=entry.getKey();DeviceProfile original=entry.getValue();
                rolledBack&=original==null?context.getSharedPreferences("phone-"+key,Context.MODE_PRIVATE).edit().clear().commit()
                        :original.write(context,key).commit();
            }
            throw new IOException(rolledBack?"저장 실패로 기존 설정을 유지했습니다":"저장 공간 부족으로 일부 설정을 복구하지 못했습니다",failure);
        }
    }
}
