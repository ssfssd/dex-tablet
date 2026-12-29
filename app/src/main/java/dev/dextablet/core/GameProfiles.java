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
        public int sensitivityY=100,acceleration;
        public boolean invertX,invertY;
        private String packageId="";
        public String app(){return packageId;}
        private int aspect;
        private final Map<Integer,Layout> layouts=new TreeMap<>();
        private void switchTo(int key){
            if(aspect==key||key==0)return;
            if(aspect!=0)layouts.put(aspect,new Layout(this));
            aspect=key;
            Layout saved=layouts.remove(key);
            if(saved!=null)saved.restore(this);
        }
        private String name;
        private Profile(String name){this.name=name;}
    }
    private static final class Layout {
        final Map<Integer,int[]> points=new TreeMap<>();
        int ax,ay,lx,ly,radius;
        Layout(Profile p){
            ax=p.anchorX;ay=p.anchorY;lx=p.lookX;ly=p.lookY;radius=p.radius;
            for(Map.Entry<Integer,int[]> e:p.mapping.entrySet())points.put(e.getKey(),e.getValue().clone());
        }
        void restore(Profile p){
            p.anchorX=ax;p.anchorY=ay;p.lookX=lx;p.lookY=ly;p.radius=radius;
            p.mapping.clear();p.mapping.putAll(points);
        }
        void write(DataOutputStream out)throws IOException{
            out.writeShort(ax);out.writeShort(ay);out.writeShort(lx);out.writeShort(ly);
            out.writeByte(radius);out.writeShort(points.size());
            for(Map.Entry<Integer,int[]> e:points.entrySet()){
                out.writeInt(e.getKey());out.writeShort(e.getValue()[0]);out.writeShort(e.getValue()[1]);
            }
        }
    }
    private int aspect;
    public void aspect(int width,int height){
        if(width<1||height<1)return;
        double ratio=(double)Math.max(width,height)/Math.min(width,height);
        int group=ratio<1.17?1:ratio<1.42?2:ratio<1.55?3:ratio<1.69?4:ratio<1.91?5:6;
        aspect=width>=height?group:group+6;
        current().switchTo(aspect);
    }
    public boolean hasLinked(){for(Profile p:list)if(!p.packageId.isEmpty())return true;return false;}
    public Set<Integer> mappedKeys(){
        Set<Integer> keys=new HashSet<>();
        for(Profile p:list){
            if(p.stick)keys.addAll(Arrays.asList(51,29,47,32));
            keys.addAll(p.mapping.keySet());
            for(Layout l:p.layouts.values())keys.addAll(l.points.keySet());
        }
        return keys;
    }
    public int linked(String id){
        if(id!=null&&!id.isEmpty())for(int i=0;i<list.size();i++)if(id.equals(list.get(i).packageId))return i;
        return -1;
    }
    public boolean activate(String id){int i=linked(id);if(i<0)return false;select(i);return true;}
    public void link(String id){
        if(!id.isEmpty()&&!StreamOptions.packageName(id))throw new IllegalArgumentException("앱의 패키지 이름을 확인하세요");
        int index=linked(id);
        if(index>=0&&index!=active)throw new IllegalArgumentException("다른 프로필에서 사용 중인 앱입니다");
        current().packageId=id;
    }
    public static final int MAX_TEXT=2*1024*1024;
    private static final String HEADER="DeXTablet Games 1\n";
    public String exportText(){return HEADER+encode();}
    public static GameProfiles importText(String text){
        if(text==null||text.length()>MAX_TEXT||!text.startsWith(HEADER))
            throw new IllegalArgumentException("DeX Tablet 매핑 파일이 아닙니다");
        try{return decode(text.substring(HEADER.length()).trim());}
        catch(IOException|IllegalArgumentException ex){throw new IllegalArgumentException("게임 프로필 데이터가 잘못되었습니다");}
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
    public void select(int index){active=range(index,0,list.size()-1);current().switchTo(aspect);}
    private String validName(String name){
        name=name.trim();
        if(name.isEmpty()||name.length()>32||name.indexOf('\n')>=0)
            throw new IllegalArgumentException("프로필 이름을 1~32자로 입력하세요");
        for(Profile item:list)if(name.equals(item.name))throw new IllegalArgumentException("이미 사용 중인 이름입니다");
        return name;
    }
    public void create(String name){
        if(list.size()>=LIMIT)throw new IllegalArgumentException("프로필은 32개까지 만들 수 있습니다");
        list.add(new Profile(validName(name)));select(list.size()-1);
    }
    public void duplicate(String name){
        // Decode once to detach every saved aspect and all mutable key coordinates.
        if(list.size()>=LIMIT)throw new IllegalArgumentException("프로필은 32개까지 만들 수 있습니다");
        String next=validName(name);
        Profile copy=snapshot(encode()).current();
        copy.name=next;copy.packageId="";
        list.add(copy);select(list.size()-1);
    }
    private static GameProfiles snapshot(String encoded){
        try{return decode(encoded);}catch(IOException e){throw new IllegalArgumentException("프로필을 복구할 수 없습니다",e);}
    }
    public void restore(String encoded){
        GameProfiles before=snapshot(encoded);
        list.clear();list.addAll(before.list);select(before.index());
    }
    public void rename(String name){
        if(!name().equals(name.trim()))current().name=validName(name);
    }
    public void deleteCurrent(){
        if(list.size()==1)throw new IllegalArgumentException("프로필 한 개는 남겨 두세요");
        list.remove(active);select(Math.min(active,list.size()-1));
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
            out.writeByte(2);out.writeByte(active);out.writeByte(list.size());
            for(Profile p:list){
                out.writeUTF(p.name);out.writeBoolean(p.mouseTouch);out.writeBoolean(p.stick);out.writeBoolean(p.look);
                out.writeUTF(p.packageId);out.writeShort(p.sensitivity);out.writeShort(p.sensitivityY);
                out.writeByte(p.acceleration);out.writeBoolean(p.invertX);out.writeBoolean(p.invertY);
                out.writeByte(p.aspect);new Layout(p).write(out);
                out.writeByte(p.layouts.size());
                for(Map.Entry<Integer,Layout> entry:p.layouts.entrySet()){
                    out.writeByte(entry.getKey());entry.getValue().write(out);
                }
            }
        }catch(IOException impossible){throw new IllegalStateException(impossible);}
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }
    private static int readUnit(DataInputStream in)throws IOException{return range(in.readUnsignedShort(),0,SCALE);}
    private static void readLayout(DataInputStream in,Profile p,boolean legacy)throws IOException{
        p.anchorX=readUnit(in);p.anchorY=readUnit(in);p.lookX=readUnit(in);p.lookY=readUnit(in);
        p.radius=range(in.readUnsignedByte(),2,30);
        if(legacy)p.sensitivityY=p.sensitivity=range(in.readUnsignedShort(),10,400);
        int bindings=range(in.readUnsignedShort(),0,1024);
        for(int k=0;k<bindings;k++){
            int key=range(in.readInt(),1,65535);
            if(p.mapping.put(key,new int[]{readUnit(in),readUnit(in)})!=null)throw new IOException("중복 키");
        }
    }
    private static GameProfiles decode(String encoded)throws IOException{
        GameProfiles g=new GameProfiles();g.list.clear();
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))){
            int version=range(in.readUnsignedByte(),1,2);
            int idx=in.readUnsignedByte(),count=range(in.readUnsignedByte(),1,LIMIT);
            for(int i=0;i<count;i++){
                g.create(in.readUTF());Profile p=g.current();
                p.mouseTouch=in.readBoolean();p.stick=in.readBoolean();p.look=in.readBoolean();
                if(version==1){readLayout(in,p,true);continue;}
                g.link(in.readUTF());p.sensitivity=range(in.readUnsignedShort(),10,400);
                p.sensitivityY=range(in.readUnsignedShort(),10,400);p.acceleration=range(in.readUnsignedByte(),0,100);
                p.invertX=in.readBoolean();p.invertY=in.readBoolean();p.aspect=range(in.readUnsignedByte(),0,12);
                readLayout(in,p,false);
                int extra=range(in.readUnsignedByte(),0,11);
                for(int j=0;j<extra;j++){
                    int key=range(in.readUnsignedByte(),1,12);
                    if(key==p.aspect||p.layouts.containsKey(key))throw new IOException("중복 화면");
                    Profile other=new Profile("");readLayout(in,other,false);p.layouts.put(key,new Layout(other));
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
