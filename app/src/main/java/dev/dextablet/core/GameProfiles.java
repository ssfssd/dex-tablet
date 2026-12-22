package dev.dextablet.core;

import java.io.*;
import java.util.*;

/** Per-phone named profiles. Positions use 1/10000 of each display axis, including both endpoints. */
public final class GameProfiles {
    private static final int LIMIT=32, SCALE=10000;
    public static final class Profile {
        public final Map<Integer,int[]> mapping=new TreeMap<>();
        public boolean mouseTouch=true,stick,look;
        public int anchorX=1700,anchorY=7600,lookX=7300,lookY=4900,radius=10,sensitivity=100;
        private String name;
        private Profile(String name){this.name=name;}
    }
    private final List<Profile> list=new ArrayList<>();
    private int active;
    public GameProfiles(){list.add(new Profile("기본"));}
    public Profile current(){return list.get(active);}
    public String name(){return current().name;}
    public String[] names(){
        String[] result=new String[list.size()];
        for(int i=0;i<result.length;i++)result[i]=list.get(i).name;
        return result;
    }
    public int index(){return active;}
    public void select(int index){active=range(index,0,list.size()-1);}
    private String validName(String name){
        name=name.trim();
        if(name.isEmpty()||name.length()>32||name.indexOf('\n')>=0)
            throw new IllegalArgumentException("프로필 이름을 1~32자로 입력하세요");
        for(Profile item:list)if(name.equals(item.name))throw new IllegalArgumentException("이미 사용 중인 이름입니다");
        return name;
    }
    public void create(String name){
        if(list.size()>=LIMIT)throw new IllegalArgumentException("프로필은 32개까지 만들 수 있습니다");
        list.add(new Profile(validName(name)));active=list.size()-1;
    }
    public void rename(String name){
        if(!name().equals(name.trim()))current().name=validName(name);
    }
    public void deleteCurrent(){
        if(list.size()==1)throw new IllegalArgumentException("프로필 한 개는 남겨 두세요");
        list.remove(active);active=Math.min(active,list.size()-1);
    }
    public static int unit(int pixel,int extent){
        return (int)Math.round((double)SCALE*clamp(pixel,extent)/Math.max(1,extent-1));
    }
    public static int pixel(int value,int extent){
        return clamp((int)Math.round((double)(extent-1)*value/SCALE),extent);
    }
    private static int clamp(int v,int extent){return Math.max(0,Math.min(extent-1,v));}
    private static int range(int value,int min,int max){
        if(value<min||value>max)throw new IllegalArgumentException("프로필 설정 범위 오류");
        return value;
    }
    public String encode(){
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(bytes)){
            out.writeByte(1);out.writeByte(active);out.writeByte(list.size());
            for(Profile item:list){
                out.writeUTF(item.name);out.writeBoolean(item.mouseTouch);out.writeBoolean(item.stick);out.writeBoolean(item.look);
                out.writeShort(item.anchorX);out.writeShort(item.anchorY);out.writeShort(item.lookX);out.writeShort(item.lookY);
                out.writeByte(item.radius);out.writeShort(item.sensitivity);out.writeShort(item.mapping.size());
                for(Map.Entry<Integer,int[]> e:item.mapping.entrySet()){
                    out.writeInt(e.getKey());out.writeShort(e.getValue()[0]);out.writeShort(e.getValue()[1]);
                }
            }
        }catch(IOException impossible){throw new IllegalStateException(impossible);}
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }
    private static int readUnit(DataInputStream in)throws IOException{return range(in.readUnsignedShort(),0,SCALE);}
    private static GameProfiles decode(String encoded)throws IOException{
        GameProfiles g=new GameProfiles();g.list.clear();
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))){
            range(in.readUnsignedByte(),1,1);
            int idx=in.readUnsignedByte(),count=range(in.readUnsignedByte(),1,LIMIT);
            for(int i=0;i<count;i++){
                g.create(in.readUTF());Profile p=g.current();
                p.mouseTouch=in.readBoolean();p.stick=in.readBoolean();p.look=in.readBoolean();
                p.anchorX=readUnit(in);p.anchorY=readUnit(in);p.lookX=readUnit(in);p.lookY=readUnit(in);
                p.radius=range(in.readUnsignedByte(),2,30);p.sensitivity=range(in.readUnsignedShort(),10,400);
                int bindings=range(in.readUnsignedShort(),0,1024);
                for(int k=0;k<bindings;k++){
                    int key=range(in.readInt(),1,65535);
                    p.mapping.put(key,new int[]{readUnit(in),readUnit(in)});
                }
            }
            g.select(idx);if(in.read()!=-1)throw new IOException("잘못된 프로필 형식");
        }
        return g;
    }
    public static GameProfiles read(String encoded,Set<String> legacy,boolean mouse){
        if(encoded!=null)try{return decode(encoded);}catch(IllegalArgumentException|IOException ignored){}
        GameProfiles g=new GameProfiles();g.current().mouseTouch=mouse;
        for(String entry:legacy){
            String[] parts=entry.split(",");
            if(parts.length!=3)continue;
            try{
                int key=range(Integer.parseInt(parts[0]),1,65535);
                int x=range(Integer.parseInt(parts[1]),0,100),y=range(Integer.parseInt(parts[2]),0,100);
                g.current().mapping.put(key,new int[]{x*100,y*100});
            }catch(IllegalArgumentException ignored){}
        }
        return g;
    }
}
