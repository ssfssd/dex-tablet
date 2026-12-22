package dev.dextablet.core;

import java.util.*;

public final class FolderPath {
    private final Set<String> used=new HashSet<>();
    public static final int MAX_ENTRIES=5000;
    public static String remote(String path){
        if(path==null||!path.startsWith("/sdcard/"))throw new IllegalArgumentException("공유 저장소의 폴더를 선택하세요");
        check(path.substring(8));return path;
    }
    private static void part(String value){
        if(value==null||value.trim().isEmpty()||value.equals(".")||value.equals("..")
                ||value.indexOf('/')>=0||value.indexOf('\\')>=0||value.matches("(?s).*\\p{Cntrl}.*"))
            throw new IllegalArgumentException("허용하지 않는 파일 이름");
    }
    public static String check(String relative){
        String[] parts=relative.split("/",-1);
        if(parts.length>32||relative.length()>3000)throw new IllegalArgumentException("폴더 경로가 너무 깁니다");
        for(String s:parts)part(s);
        return relative;
    }
    public String child(String dir,String name){
        if(used.size()>=MAX_ENTRIES)throw new IllegalArgumentException("폴더당 최대 5,000개 항목을 전송할 수 있습니다");
        part(name);
        String prefix=dir.isEmpty()?"":check(dir)+"/";
        String path=check(prefix+name);
        int dot=name.lastIndexOf('.');
        String stem=dot>0?name.substring(0,dot):name,ext=dot>0?name.substring(dot):"";
        for(int i=2;!used.add(path.toLowerCase(Locale.ROOT));i++)path=check(prefix+stem+" ("+i+")"+ext);
        return path;
    }
    public static String parent(String relative){int pos=relative.lastIndexOf('/');return pos<0?"":relative.substring(0,pos);}
    public static String leaf(String relative){return relative.substring(relative.lastIndexOf('/')+1);}
}
