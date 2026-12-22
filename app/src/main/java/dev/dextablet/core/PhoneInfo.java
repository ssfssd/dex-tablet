package dev.dextablet.core;

import java.util.*;
import java.util.regex.*;

public final class PhoneInfo {
    private PhoneInfo(){}
    private static final Pattern DISPLAY=Pattern.compile("^\\s*Display #([0-9]+)\\b");
    private static final Pattern COMPONENT=Pattern.compile("(?:^|\\s)([A-Za-z][A-Za-z0-9_.]+)/[.A-Za-z0-9_$]+");
    public static String foreground(String dump,int target){
        int current=-1;
        for(String line:dump.split("\n")){
            Matcher screen=DISPLAY.matcher(line);
            if(screen.find()){
                try{current=Integer.parseInt(screen.group(1));}catch(NumberFormatException ex){current=-1;}
            }else if(current==target&&(line.contains("ResumedActivity")||line.contains("mFocusedApp"))){
                Matcher component=COMPONENT.matcher(line);
                if(component.find()&&StreamOptions.packageName(component.group(1)))return component.group(1);
            }
        }
        return null;
    }
    public static List<String> launchers(String dump){
        Set<String> result=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for(String line:dump.split("\n")){
            Matcher m=COMPONENT.matcher(line.trim());
            if(m.matches()&&StreamOptions.packageName(m.group(1)))result.add(m.group(1));
        }
        return new ArrayList<>(result);
    }
    private static int field(String value,String name){
        Matcher m=Pattern.compile("(?m)^\\s*"+name+":\\s*([0-9]{1,6})\\s*$").matcher(value);
        return m.find()?Integer.parseInt(m.group(1)):-1;
    }
    public static String battery(String text){
        return battery(field(text,"level"),field(text,"scale"),field(text,"status"));
    }
    public static String battery(int level,int scale,int status){
        if(scale<1||level<0||level>scale)return "확인 불가";
        return Math.round(100f*level/scale)+"%"+(status==2?" · 충전 중":status==5?" · 충전 완료":status==3||status==4?" · 충전 안 함":"");
    }
}
