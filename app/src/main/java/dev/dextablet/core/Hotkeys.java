package dev.dextablet.core;

import java.util.Set;

/** Modifier bit mask: Ctrl 1, Alt 2, Shift 4, Meta 8. Zero key turns the action off. */
public final class Hotkeys {
    public static final int GAME=0,LOOK=1,EXIT=2,UNLOCK=3,FULL=4,OVERLAY=5,REFRESH=6,DOCK=7;
    public static final String[] NAMES={"게임 전환","시점 잠금 전환","종료 메뉴","시점 해제","전체 화면","매핑 표시","영상 새로고침","앱 독"};
    private final int[] keys={139,138,111,111,0,0,0,0};
    private final int[] mods={0,0,3,0,0,0,0,0};
    public int key(int i){return keys[i];}
    public int mask(int i){return mods[i];}
    public int resolve(int key,int mask){
        if(key!=0)for(int i=0;i<keys.length;i++)if(keys[i]==key&&mods[i]==mask)return i;
        return -1;
    }
    public void bind(int action,int key,int mask){
        if(key<0||key>65535||mask<0||mask>15)throw new IllegalArgumentException("잘못된 키");
        int old=resolve(key,mask);
        if(old>=0&&old!=action)throw new IllegalArgumentException(NAMES[old]+"에 이미 지정한 키입니다");
        keys[action]=key;mods[action]=key==0?0:mask;
    }
    public void protectLegacy(Set<Integer> mapped){
        for(int i=0;i<keys.length;i++)if(keys[i]!=0&&mods[i]==0&&mapped.contains(keys[i])){
            if(resolve(keys[i],3)<0)mods[i]=3;else keys[i]=0;
        }
    }
    public String encode(){
        StringBuilder s=new StringBuilder();
        for(int i=0;i<keys.length;i++)s.append(keys[i]*16+mods[i]).append(',');
        return s.toString();
    }
    public static Hotkeys read(String text){
        Hotkeys h=new Hotkeys();
        if(text==null)return h;
        try{
            String[] parts=text.split(",");
            if(parts.length!=h.keys.length)return h;
            java.util.Arrays.fill(h.keys,0);
            for(int i=0;i<h.keys.length;i++){int v=Integer.parseInt(parts[i]);h.bind(i,v/16,v%16);}
            return h;
        }catch(IllegalArgumentException e){return new Hotkeys();}
    }
}
