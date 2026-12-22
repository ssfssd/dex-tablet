package dev.dextablet.core;

import java.nio.*;
import java.util.Arrays;

/** A standard gamepad with four signed axes, two analogue triggers, buttons and a hat. */
public final class ControllerHid {
    private static final byte[] DESCRIPTOR=descriptor();
    private static byte[] descriptor(){
        String hex="05010905a101"+
                "093009310933093416018026ff7f751095048102"+
                "09320935150026ff03751095028102"+
                "05091901291015002501750195108102"+
                "05010939150125083500463b016514750495018142"+
                "6500750495018103c0";
        byte[] data=new byte[hex.length()/2];
        for(int i=0;i<data.length;i++)data[i]=(byte)Integer.parseInt(hex.substring(i*2,i*2+2),16);
        return data;
    }
    private final int id;
    private int buttons,pad,hx,hy;
    private final short[] axes=new short[6];
    public ControllerHid(int id){this.id=id;}
    public byte[] create(){return ScrcpyWire.createHid(id,"DeX Tablet Gamepad",DESCRIPTOR);}
    public byte[] destroy(){return ScrcpyWire.destroyHid(id);}
    public void reset(){buttons=pad=hx=hy=0;Arrays.fill(axes,(short)0);}
    public boolean button(int code,boolean down){
        if(code>=19&&code<=22){
            int mask=1<<(code-19);pad=down?pad|mask:pad&~mask;return true;
        }
        int bit;
        switch(code){
            case 96:bit=0;break;case 97:bit=1;break;case 99:bit=3;break;case 100:bit=4;break;
            case 102:bit=6;break;case 103:bit=7;break;case 104:bit=8;break;case 105:bit=9;break;
            case 109:bit=10;break;case 108:bit=11;break;case 110:bit=12;break;
            case 106:bit=13;break;case 107:bit=14;break;default:return false;
        }
        buttons=down?buttons|(1<<bit):buttons&~(1<<bit);return true;
    }
    private static short axis(float v){return (short)(Math.abs(v)<.08f?0:Math.round(Math.max(-1f,Math.min(1f,v))*32767));}
    private static short trigger(float v){return (short)Math.round(Math.max(0f,Math.min(1f,v))*1023);}
    public void sticks(float x,float y,float rx,float ry,float l,float r,float hatX,float hatY){
        axes[0]=axis(x);axes[1]=axis(y);axes[2]=axis(rx);axes[3]=axis(ry);axes[4]=trigger(l);axes[5]=trigger(r);
        hx=Math.round(hatX);hy=Math.round(hatY);
    }
    private int direction(){
        int x=hx!=0?hx:((pad>>3)&1)-((pad>>2)&1);
        int y=hy!=0?hy:((pad>>1)&1)-(pad&1);
        if(y<0)return x==0?1:x>0?2:8;
        if(y>0)return x==0?5:x>0?4:6;
        return x==0?0:x>0?3:7;
    }
    public byte[] report(){
        ByteBuffer value=ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN);
        for(short v:axes)value.putShort(v);
        value.putShort((short)buttons).put((byte)direction());
        return ScrcpyWire.hidReport(id,value.array());
    }
}
