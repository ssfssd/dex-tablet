package dev.dextablet.core;

import java.util.*;

/** Stable IDs shared by the tablet toolbar, fullscreen menu and backups. */
public enum ToolLayout {
    FULL("전체 화면","full",0), DOCK("앱 독","apps",0), BACK("뒤로","back",0), HOME("홈","home",0),
    RECENT("최근 앱","display",0), PHONE("폰 화면","phone",0), STATS("성능","performance",0),
    REFRESH("영상 새로고침","refresh",0),
    GAME("게임 매핑","game",1), PLAY("게임 모드","play",1), MAP("키 위치 표시","game",1),
    LOOK("마우스 시점","mouse",1), LANG("한/영 전환","keyboard",1), KEYS("폰 키보드 설정","keyboard",1),
    FILES("파일 전송","files",2), CLIP("클립보드","clip",2), SOUND("소리","sound",2),
    SETTINGS("고급 설정","settings",2);
    public final String label,icon;
    public final int group;
    ToolLayout(String label,String icon,int group){this.label=label;this.icon=icon;this.group=group;}
    public static ToolLayout[] defaults(){return new ToolLayout[]{FULL,DOCK,BACK,GAME,FILES,STATS};}
    public static String encode(ToolLayout[] pins){
        StringJoiner result=new StringJoiner(",");
        for(ToolLayout pin:pins)result.add(pin.name());
        return result.toString();
    }
    public static ToolLayout[] parse(String value){
        if(value==null||value.length()>100)throw new IllegalArgumentException("도구 설정 오류");
        String[] parts=value.split(",",-1);
        LinkedHashSet<ToolLayout> layout=new LinkedHashSet<>();
        for(String part:parts)layout.add(valueOf(part));
        if(parts.length!=6||layout.size()!=6)throw new IllegalArgumentException("서로 다른 도구 6개를 선택하세요");
        return layout.toArray(new ToolLayout[0]);
    }
    public static ToolLayout[] read(String value){
        try{return parse(value);}catch(IllegalArgumentException e){return defaults();}
    }
}
