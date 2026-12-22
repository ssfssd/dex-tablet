package dev.dextablet;

import android.content.Context;
import android.hardware.input.InputManager;
import android.view.*;
import dev.dextablet.core.ControllerHid;
import java.util.*;
import java.util.function.Consumer;

/** Bind Android input device ids to session-local UHID handles. */
final class ControllerBridge implements InputManager.InputDeviceListener {
    private final InputManager inputs;
    private final Consumer<byte[]> send;
    private final Map<Integer,ControllerHid> connected=new HashMap<>();
    private int next=2;
    private boolean enabled;
    ControllerBridge(Context context,Consumer<byte[]> send){
        inputs=context.getSystemService(InputManager.class);this.send=send;
    }
    void enable(boolean active){
        if(active==enabled||inputs==null)return;
        enabled=active;
        if(active)inputs.registerInputDeviceListener(this,null);
        else{
            inputs.unregisterInputDeviceListener(this);
            for(ControllerHid pad:connected.values())send.accept(pad.destroy());
            connected.clear();next=2;
        }
    }
    @Override public void onInputDeviceAdded(int id){}
    @Override public void onInputDeviceChanged(int id){onInputDeviceRemoved(id);}
    @Override public void onInputDeviceRemoved(int id){
        ControllerHid pad=connected.remove(id);
        if(pad!=null)send.accept(pad.destroy());
    }
    void release(){
        for(ControllerHid pad:connected.values()){pad.reset();send.accept(pad.report());}
    }
    private ControllerHid controller(int id){
        ControllerHid pad=connected.get(id);
        if(pad==null&&connected.size()<4){
            pad=new ControllerHid(next++);connected.put(id,pad);send.accept(pad.create());
        }
        return pad;
    }
    boolean key(KeyEvent e){
        if(!enabled)return false;
        InputDevice d=e.getDevice();
        if(!e.isFromSource(InputDevice.SOURCE_GAMEPAD)&&(d==null||
                !(d.supportsSource(InputDevice.SOURCE_GAMEPAD)||d.supportsSource(InputDevice.SOURCE_JOYSTICK))))return false;
        int code=e.getKeyCode();
        if(!KeyEvent.isGamepadButton(code)&&(code<19||code>22))return false;
        ControllerHid pad=controller(e.getDeviceId());
        if(pad==null||!pad.button(code,e.getAction()==KeyEvent.ACTION_DOWN))return false;
        if(e.getRepeatCount()==0)send.accept(pad.report());
        return true;
    }
    private static float value(MotionEvent e,int primary,int fallback){
        InputDevice d=e.getDevice();
        return e.getAxisValue(d!=null&&d.getMotionRange(primary,e.getSource())==null?fallback:primary);
    }
    boolean motion(MotionEvent e){
        if(!enabled||!e.isFromSource(InputDevice.SOURCE_JOYSTICK)||e.getActionMasked()!=MotionEvent.ACTION_MOVE)return false;
        ControllerHid pad=controller(e.getDeviceId());
        if(pad==null)return false;
        pad.sticks(e.getAxisValue(MotionEvent.AXIS_X),e.getAxisValue(MotionEvent.AXIS_Y),
                value(e,MotionEvent.AXIS_Z,MotionEvent.AXIS_RX),value(e,MotionEvent.AXIS_RZ,MotionEvent.AXIS_RY),
                value(e,MotionEvent.AXIS_LTRIGGER,MotionEvent.AXIS_BRAKE),value(e,MotionEvent.AXIS_RTRIGGER,MotionEvent.AXIS_GAS),
                e.getAxisValue(MotionEvent.AXIS_HAT_X),e.getAxisValue(MotionEvent.AXIS_HAT_Y));
        send.accept(pad.report());return true;
    }
}
