package dev.dextablet.core;

import java.io.*;
import java.math.BigInteger;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.crypto.Cipher;

/** No phone, credentials or personal files: all peer/file data is synthetic. */
public final class CoreTests {
    interface Checked { void run() throws Exception; }
    static int passed;
    static void test(String name,Checked body) throws Exception {
        body.run();passed++;System.out.println("PASS "+name);
    }
    static void check(boolean b){if(!b)throw new AssertionError();}
    static void equal(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void bytes(byte[] a,byte[] b){if(!Arrays.equals(a,b))throw new AssertionError("byte mismatch");}
    static void rejects(Checked f) throws Exception {try{f.run();}catch(IOException|IllegalArgumentException expected){return;}throw new AssertionError("expected rejection");}
    static byte[] utf(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static byte[] packet(AdbWire.Packet p)throws IOException{ByteArrayOutputStream b=new ByteArrayOutputStream();AdbWire.write(b,p);return b.toByteArray();}
    static ByteArrayInputStream input(byte[] b){return new ByteArrayInputStream(b);}
    static byte[] concat(byte[]...parts)throws IOException{ByteArrayOutputStream b=new ByteArrayOutputStream();for(byte[] p:parts)b.write(p);return b.toByteArray();}
    static byte[] media(long flags,byte[] data){return ByteBuffer.allocate(12+data.length).putLong(flags).putInt(data.length).put(data).array();}
    static byte[] session(int w,int h){return ByteBuffer.allocate(12).putInt(0x80000000).putInt(w).putInt(h).array();}
    static byte[] sync(String id,byte[] data){return ByteBuffer.allocate(8+data.length).order(ByteOrder.LITTLE_ENDIAN).putInt(AdbWire.command(id)).putInt(data.length).put(data).array();}
    static byte[] dent(String name,int mode,int size){byte[] b=utf(name);return ByteBuffer.allocate(20+b.length).order(ByteOrder.LITTLE_ENDIAN).putInt(AdbWire.command("DENT")).putInt(mode).putInt(size).putInt(0).putInt(b.length).put(b).array();}

    public static void main(String[] args)throws Exception{
        test("A lone control packet exposes slow or missing ADB acknowledgements without a second input",()->{
            AtomicLong now=new AtomicLong(1000000000L);
            SessionStats stats=new SessionStats(now::get);
            AdbConnection adb=dummy();AdbConnection.Stream c=adb.new Stream(11);
            c.observeControl(stats);c.okay(17);
            equal(stats.ackDelayNanos(),-1L);
            stats.write(ScrcpyWire.key(0,29,0,0),c::write);
            now.addAndGet(151000000);
            equal(stats.ackDelayNanos(),151000000L);equal(stats.usbDelayNanos(),0L);
            c.okay(17);now.addAndGet(1000000);equal(stats.ackDelayNanos(),151000000L);
            check(stats.snapshot(new ControlQueue()).contains("응답 151.0"));
            now.addAndGet(3500000000L);equal(stats.ackDelayNanos(),-1L);
            c.close();adb.close();
        });
        test("Downloads retain choices across folders and retry only failed or unfinished jobs",()->{
            TransferPlan.Selection files=new TransferPlan.Selection();
            files.choose("/a/report.pdf",true);files.choose("/b/report.pdf",true);files.choose("/a/remove",true);
            files.choose("/a/remove",false);check(files.contains("/a/report.pdf"));
            files.choose("/b/report.pdf",true);files.choose("/c/file",true);files.choose("/d/file",true);
            equal(files.paths(),Arrays.asList("/a/report.pdf","/b/report.pdf","/c/file","/d/file"));
            TransferPlan jobs=new TransferPlan(files.paths().size());
            equal(jobs.take(),0);jobs.finish(true);
            equal(jobs.take(),1);jobs.finish(false);
            equal(jobs.take(),2);jobs.cancel();jobs.finish(false);equal(jobs.take(),-1);
            equal(jobs.success(),1);check(jobs.cancelled());
            equal(jobs.retryIndices(),Arrays.asList(1,2,3));
            TransferPlan next=jobs.retry();equal(next.total(),3);equal(next.take(),1);next.finish(true);
            equal(next.take(),2);next.finish(true);equal(next.take(),3);next.finish(true);
            equal(next.take(),-1);check(next.retryIndices().isEmpty());equal(next.success(),3);
            files.clear();check(files.paths().isEmpty());
        });
        test("Quick start never guesses an unknown phone or overrides manual stop",()->{
            QuickStart q=new QuickStart();
            q.attached("usb1");
            check(!q.consume("usb1",null,true));
            check(!q.consume("usb1","known",true));
            q.attached("usb1");check(!q.consume("usb2","known",true));
            check(!q.consume("usb1","known",false));
            q.attached("usb1");check(q.consume("usb1","known",true));
            check(!q.consume("usb1","known",true));
            q.attached("usb1");q.cancel();check(!q.consume("usb1","known",true));
        });
        test("WASD diagonals share one pointer, mouse look moves independently and loss of focus releases both",()->{
            ArrayList<byte[]> events=new ArrayList<>();
            TouchState t=new TouchState(events::add);GamePad g=new GamePad(t);
            GameProfiles.Profile p=new GameProfiles().current();
            check(!g.key(51,true,p,1920,1080));
            p.stick=p.look=true;p.anchorX=p.anchorY=5000;
            check(g.key(51,true,p,1920,1080));equal(t.count(),1);
            equal(events.size(),2);equal(ByteBuffer.wrap(events.get(1)).getInt(14),432);
            g.key(32,true,p,1920,1080);equal(t.count(),1);
            ByteBuffer diagonal=ByteBuffer.wrap(events.get(2));
            check(diagonal.getInt(10)>960&&diagonal.getInt(14)<540);
            equal(Math.round(Math.hypot(diagonal.getInt(10)-960,diagonal.getInt(14)-540)),107L);
            g.look(11,-26,p,1920,1080);equal(t.count(),2);
            int last=events.size();g.look(7000,2000,p,1920,1080);check(events.size()>last);
            for(byte[] m:events){ByteBuffer b=ByteBuffer.wrap(m);check(b.getInt(10)>=0&&b.getInt(10)<1920&&b.getInt(14)>=0&&b.getInt(14)<1080);}
            g.stopLook();equal(t.count(),1);g.key(32,false,p,1920,1080);g.key(51,false,p,1920,1080);equal(t.count(),0);
            g.key(29,true,p,1920,1080);g.look(2,2,p,1920,1080);g.release();equal(t.count(),0);
            check(!g.key(45,true,p,1920,1080));
        });
        test("Saved game coordinates round trip every pixel and import 0.5.0 percent bindings",()->{
            for(int extent:new int[]{1080,1920,2560,3200,4096,8192})for(int x=0;x<extent;x++)
                equal(GameProfiles.pixel(GameProfiles.unit(x,extent),extent),x);
            GameProfiles games=GameProfiles.read(null,new HashSet<>(Arrays.asList("29,61,88","bad","0,4,2","30,101,50")),false);
            check(Arrays.equals(games.current().mapping.get(29),new int[]{6100,8800}));
            equal(games.current().mapping.size(),1);check(!games.current().mouseTouch);
            games.create("액션, 게임");games.current().mapping.put(29,new int[]{6133,8877});
            games.current().stick=true;games.current().look=true;games.current().radius=11;games.current().sensitivity=130;
            games.current().anchorX=1700;games.current().lookY=4350;
            rejects(()->games.create("액션, 게임"));rejects(()->games.create("  "));
            GameProfiles restored=GameProfiles.read(games.encode(),Collections.emptySet(),true);
            equal(restored.name(),"액션, 게임");equal(restored.current().mapping.get(29)[1],8877);
            check(restored.current().stick&&restored.current().look);
            equal(restored.current().radius,11);equal(restored.current().sensitivity,130);
            equal(restored.current().anchorX,1700);equal(restored.current().lookY,4350);
            restored.select(0);equal(restored.current().mapping.get(29)[0],6100);
            restored.select(1);restored.deleteCurrent();equal(restored.names().length,1);
            rejects(restored::deleteCurrent);
        });
        test("Adaptive quality ignores idle screens and short spikes, requires sustained active strain",()->{
            AdaptiveQuality a=new AdaptiveQuality();
            check(!a.sample(1000,0,0,0,0,0));
            for(int i=2;i<=25;i++)check(!a.sample(i*1000L,i,i,0,150000000,100000000));
            for(int i=1;i<=4;i++)check(!a.sample(25000+i*1000,25+i*60,25+i*30,i*30,0,0));
            check(!a.sample(30000,325,205,120,0,0));
            for(int i=1;i<=5;i++)equal(a.sample(30000+i*1000,325+i*60,205+i*30,120+i*30,0,0),i==5);
            check(!a.sample(39000,925,505,420,0,0));
            equal(AdaptiveQuality.nextEdge(1920),1600);
            equal(AdaptiveQuality.nextEdge(1280),960);
            equal(AdaptiveQuality.nextEdge(640),640);
            equal(AdaptiveQuality.lowerRate(12000000),8400000);
            equal(AdaptiveQuality.lowerRate(1000000),1000000);
        });
        test("Control transport delay and decoder turnaround are measured separately from queue wait",()->{
            AtomicLong time=new AtomicLong(1000000000L);
            SessionStats stats=new SessionStats(time::get);
            ControlQueue q=new ControlQueue();
            q.offer(ScrcpyWire.key(0,29,0,0));
            stats.write(q.take(),data->{
                time.addAndGet(153000000L);
                check(stats.snapshot(q).contains("153.0"));
                equal(q.depth(),0);
            });
            stats.submitted(101);time.addAndGet(13000000);stats.submitted(103);
            time.addAndGet(2000000L);stats.decoded(101);stats.decoded(103);
            check(stats.snapshot(q).contains("USB 153.0"));check(stats.snapshot(q).contains("디코딩 15.0"));
            stats.submitted(103);stats.resetDecoder();stats.decoded(103);
            time.addAndGet(4500000000L);
            check(!stats.snapshot(q).contains("153.0"));check(!stats.snapshot(q).contains("15.0"));
        });
        test("Game and office presets, rotation and resize respect decoder limits",()->{
            DisplayProfile.DecoderSupport all=(w,h,f)->"hw";
            DisplayProfile game=DisplayProfile.choose(3000,2000,6,all);
            equal(game.fps,120);equal(game.bitRate,16000000);
            DisplayProfile office=DisplayProfile.choose(3000,2000,5,all);
            equal(office.fps,60);equal(office.bitRate,8000000);
            int[] size=DisplayProfile.fit(1600,2560,1920,60,"hw",all);
            equal(size[0],1200);equal(size[1],1920);
            equal(DisplayProfile.fit(1600,2560,1920,60,"hw",(w,h,f)->"other"),null);
            int[] smaller=DisplayProfile.fit(1920,1200,1920,60,"hw",(w,h,f)->w<=1280?"hw":null);
            equal(smaller[0],1280);equal(smaller[1],800);
            bytes(ScrcpyWire.resize(1920,1200),new byte[]{21,7,(byte)128,4,(byte)176});
            rejects(()->ScrcpyWire.resize(-1,1200));
        });
        test("Automatic and smooth profiles prefer available 60 FPS while sharp keeps resolution",()->{
            DisplayProfile.DecoderSupport support=(w,h,fps)->fps<=30||w<=1600&&fps<=60?"codec":null;
            for(int mode:new int[]{0,4,6}){
                DisplayProfile d=DisplayProfile.choose(2560,1600,mode,support);
                equal(d.width,1600);equal(d.fps,60);
            }
            equal(DisplayProfile.choose(2560,1600,1,support).width,2560);
            equal(DisplayProfile.choose(2560,1600,1,support).fps,30);
        });
        test("A flickering first frame does not grant unlimited reconnects",()->{
            ReconnectPolicy retry=new ReconnectPolicy();
            retry.displayed("phone",true);
            for(int i=0;i<3;i++){check(retry.beginAttempt());retry.displayed("phone",true);}
            check(!retry.beginAttempt());
            retry.displayed("phone",true);check(retry.beginAttempt());retry.stable("other");
            equal(retry.delayMs(),2000);retry.stable("phone");equal(retry.delayMs(),1000);
        });
        test("ADB round trip and fragmented reads",()->{
            byte[] data=new byte[32123];new Random(1).nextBytes(data);
            byte[] encoded=packet(new AdbWire.Packet(AdbWire.WRTE,17,23,data));
            InputStream split=new FilterInputStream(input(encoded)){public int read(byte[] b,int off,int n)throws IOException{return super.read(b,off,Math.min(n,7));}};
            AdbWire.Packet got=AdbWire.read(split);equal(got.arg0,17);equal(got.arg1,23);bytes(got.data,data);
        });
        test("ADB rejects bad magic and checksum",()->{
            byte[] p=packet(new AdbWire.Packet(AdbWire.WRTE,1,2,new byte[]{1,2,3}));p[20]^=1;rejects(()->AdbWire.read(input(p)));p[20]^=1;p[25]^=1;rejects(()->AdbWire.read(input(p)));
        });
        test("ADB rejects oversized and truncated input",()->{
            byte[] p=packet(new AdbWire.Packet(AdbWire.WRTE,1,2,new byte[]{7}));ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN).putInt(12,AdbWire.MAX_PAYLOAD+1);rejects(()->AdbWire.read(input(p)));
            rejects(()->AdbWire.read(input(new byte[2])));rejects(()->AdbWire.readFully(input(new byte[0]),-1));
        });
        test("Shell filename quotation remains literal",()->equal(AdbWire.quote("a'b;$(id)"),"'a'\"'\"'b;$(id)'"));
        test("RSA authentication signs the raw ADB challenge",()->{
            KeyPairGenerator g=KeyPairGenerator.getInstance("RSA");g.initialize(2048);KeyPair k=g.generateKeyPair();
            AdbIdentity id=new AdbIdentity(k);byte[] challenge=new byte[20];new Random(2).nextBytes(challenge);
            Cipher c=Cipher.getInstance("RSA/ECB/PKCS1Padding");c.init(Cipher.DECRYPT_MODE,k.getPublic());byte[] digest=c.doFinal(id.sign(challenge));equal(digest.length,35);bytes(Arrays.copyOfRange(digest,15,35),challenge);
            rejects(()->id.sign(new byte[19]));
            String key=new String(id.publicKey(),StandardCharsets.US_ASCII);check(key.endsWith("\0"));byte[] wire=Base64.getDecoder().decode(key.split(" ")[0]);equal(wire.length,524);
            ByteBuffer b=ByteBuffer.wrap(wire).order(ByteOrder.LITTLE_ENDIAN);equal(b.getInt(),64);long inverse=Integer.toUnsignedLong(b.getInt());
            byte[] n=new byte[256];b.get(n);BigInteger modulus=little(n);equal(modulus,((RSAPublicKey)k.getPublic()).getModulus());
            equal(modulus.multiply(BigInteger.valueOf(inverse)).and(BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE)),BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE));
            byte[] rr=new byte[256];b.get(rr);equal(little(rr),BigInteger.ONE.shiftLeft(4096).mod(modulus));equal(b.getInt(),65537);
        });
        test("ADB identity persists in the app-owned directory",()->{
            File dir=new File(args[0],"synthetic-identity");check(dir.mkdir());AdbIdentity a=AdbIdentity.load(dir),b=AdbIdentity.load(dir);bytes(a.publicKey(),b.publicKey());
        });
        test("Short completed shell stream retains output",()->{
            AdbConnection adb=dummy();AdbConnection.Stream s=adb.new Stream(1);s.okay(2);s.received(utf("done"));s.ended();s.awaitReady(50);bytes(AdbWire.readFully(s,4),utf("done"));equal(s.read(),-1);adb.close();
        });
        test("Rejected service, timeout and bounded stream queue",()->{
            AdbConnection adb=dummy();AdbConnection.Stream rejected=adb.new Stream(1);rejected.ended();rejects(()->rejected.awaitReady(5));
            AdbConnection.Stream s=adb.new Stream(2);s.okay(3);s.readTimeoutMs=5;rejects(s::read);s.received(new byte[8*1024*1024]);rejects(()->s.received(new byte[]{1}));s.close();adb.close();
        });
        test("Stream close wakes a blocked stream reader",()->{
            AdbConnection adb=dummy();AdbConnection.Stream s=adb.new Stream(1);s.okay(2);AtomicInteger value=new AtomicInteger(7);
            Thread t=new Thread(()->{try{value.set(s.read());}catch(IOException e){value.set(-2);}});t.setDaemon(true);t.start();s.close();t.join(1000);check(!t.isAlive());equal(value.get(),-1);adb.close();
        });
        test("scrcpy 4.1 sessions, configuration, timestamps and resize",()->{
            InputStream s=input(concat(session(1920,1280),media(ScrcpyWire.CONFIG,new byte[]{0,0,1,103}),media(ScrcpyWire.KEY|123456L,new byte[]{9}),session(1280,1920)));
            ScrcpyWire.Frame f=ScrcpyWire.frame(s);check(f.session);equal(f.width,1920);equal(f.height,1280);
            f=ScrcpyWire.frame(s);check(f.config&&!f.key);equal(f.pts,0L);equal(f.data.length,4);
            f=ScrcpyWire.frame(s);check(f.key&&!f.config);equal(f.pts,123456L);
            f=ScrcpyWire.frame(s);check(f.session);equal(f.width,1280);equal(f.height,1920);
        });
        test("Media rejects oversized dimensions, lengths and truncation",()->{
            rejects(()->ScrcpyWire.frame(input(session(0,1080))));rejects(()->ScrcpyWire.frame(input(session(9000,1080))));
            rejects(()->ScrcpyWire.frame(input(ByteBuffer.allocate(12).putLong(0).putInt(8*1024*1024+1).array())));
            rejects(()->ScrcpyWire.frame(input(ByteBuffer.allocate(12).putLong(0).putInt(1).array())));
        });
        test("Pointer fields match the upstream big-endian protocol",()->{
            ByteBuffer b=ByteBuffer.wrap(ScrcpyWire.touch(0,-1,100,200,1920,1280,1,1,3));equal(b.remaining(),32);equal(b.get(),(byte)2);equal(b.get(),(byte)0);equal(b.getLong(),-1L);equal(b.getInt(),100);equal(b.getInt(),200);equal(b.getShort()&65535,1920);equal(b.getShort()&65535,1280);equal(b.getShort()&65535,65535);equal(b.getInt(),1);equal(b.getInt(),3);
        });
        test("Scroll fixed point saturates and retains direction",()->{
            ByteBuffer b=ByteBuffer.wrap(ScrcpyWire.scroll(1,2,1920,1280,30,-1.5f,0));b.position(13);equal(b.getShort(),(short)32767);equal(b.getShort(),(short)-3072);
        });
        test("Explicit clipboard paste preserves Korean UTF-8",()->{
            String text="한글 English 😀";ByteBuffer b=ByteBuffer.wrap(ScrcpyWire.paste(text));equal(b.get(),(byte)9);equal(b.getLong(),0L);equal(b.get(),(byte)1);equal(b.getInt(),utf(text).length);byte[] value=new byte[b.remaining()];b.get(value);bytes(value,utf(text));
            rejects(()->ScrcpyWire.paste(new String(new char[262144])));
        });
        test("UHID creation and input have valid lengths",()->{
            ByteBuffer b=ByteBuffer.wrap(ScrcpyWire.createKeyboard(HidKeyboard.DESCRIPTOR));equal(b.get(),(byte)12);equal(b.getShort(),(short)1);b.position(7);int name=b.get()&255;b.position(b.position()+name);equal(b.getShort()&65535,HidKeyboard.DESCRIPTOR.length);equal(b.remaining(),HidKeyboard.DESCRIPTOR.length);
            b=ByteBuffer.wrap(ScrcpyWire.keyboardReport(new byte[8]));equal(b.remaining(),13);equal(b.get(),(byte)13);equal(b.getShort(),(short)1);equal(b.getShort(),(short)8);
        });
        test("Keyboard chords, repeat, Korean switch and release",()->{
            HidKeyboard k=new HidKeyboard();equal(k.event(113,true)[0],(byte)1);byte[] r=k.event(29,true);equal(r[0],(byte)1);equal(r[2],(byte)4);bytes(r,k.event(29,true));r=k.event(29,false);equal(r[2],(byte)0);equal(r[0],(byte)1);bytes(k.release(),new byte[8]);equal(k.event(204,true)[2],(byte)144);equal(k.event(999,true),null);
        });
        test("Keyboard rollover preserves modifiers",()->{
            HidKeyboard k=new HidKeyboard();for(int key=29;key<36;key++)k.event(key,true);byte[] r=k.event(113,true);equal(r[0],(byte)1);for(int i=2;i<8;i++)equal(r[i],(byte)1);r=k.event(35,false);equal(r[2],(byte)4);equal(r[7],(byte)9);
        });
        test("Letterbox clicks are rejected, drags clamp to the screen",()->{
            Viewport v=new Viewport(1000,1000,1920,1080);check(v.map(500,100,false)==null);int[] p=v.map(500,500,false);equal(p[0],960);equal(p[1],540);p=v.map(-30,1200,true);equal(p[0],0);equal(p[1],1079);
            check(new Viewport(0,0,1920,1080).map(0,0,false)==null);
        });
        test("Viewport round trips for changing aspect ratios",()->{
            Random r=new Random(3);for(int i=0;i<100;i++){int w=100+r.nextInt(3000),h=100+r.nextInt(2000);Viewport v=new Viewport(500+r.nextInt(1500),500+r.nextInt(1500),w,h);int x=r.nextInt(w),y=r.nextInt(h);int[] p=v.map(v.left+(x+.5f)*v.width/w,v.top+(y+.5f)*v.height/h,false);equal(p[0],x);equal(p[1],y);}
        });
        test("Only the uniquely created display can be selected",()->{
            String list="--display-id=0 (1440x3120)\n--display-id=4 (1920x1280)";Set<Integer> before=DisplayGuard.ids("--display-id=0 (1440x3120)");equal(DisplayGuard.uniqueNewDisplay(before,list,1920,1280),4);equal(DisplayGuard.uniqueNewDisplay(before,list+"\n--display-id=5 (1920x1280)",1920,1280),-1);equal(DisplayGuard.uniqueNewDisplay(DisplayGuard.ids(list),list,1920,1280),-1);equal(DisplayGuard.virtualId("[server] INFO: New display: 1920x1280/240 (id=6)"),6);
        });
        test("Recovery never overwrites a changed overlay setting",()->{
            check(DisplayGuard.mayRestore("1920x1280/240","1920x1280/240"));check(!DisplayGuard.mayRestore("other","1920x1280/240"));check(!DisplayGuard.mayRestore("null",null));check(DisplayGuard.empty("null"));check(DisplayGuard.empty(""));
        });
        test("Generic tablet profiles preserve 16:10, 4:3 and portrait aspect ratios",()->{
            for(int[] size:new int[][]{{2560,1600},{2048,1536},{1200,1920},{1920,1280}}){
                DisplayProfile p=DisplayProfile.choose(size[0],size[1],0,(w,h,fps)->"fixture-decoder");
                check(Math.max(p.width,p.height)<=1920);equal(p.width%16,0);equal(p.height%16,0);
                check(Math.abs((double)p.width/p.height-(double)size[0]/size[1])<0.04);
                check(p.dpi>=120&&p.dpi<=320);check(p.bitRate>=2000000&&p.bitRate<=12000000);
            }
        });
        test("Generic profile reduces frame rate before resolution",()->{
            DisplayProfile p=DisplayProfile.choose(2560,1600,0,(w,h,fps)->fps<=30?"slow-decoder":null);
            equal(p.width,1920);equal(p.fps,30);equal(p.decoder,"slow-decoder");
        });
        test("Generic profile falls back to a decoder-supported resolution",()->{
            DisplayProfile p=DisplayProfile.choose(2560,1600,1,(w,h,fps)->w<=1280&&h<=800&&fps<=30?"limited-decoder":null);
            equal(p.width,1280);equal(p.height,800);equal(p.fps,30);
        });
        test("Light profile limits resolution and frame rate without upscaling",()->{
            DisplayProfile large=DisplayProfile.choose(3840,2400,2,(w,h,fps)->"fixture");equal(large.width,1280);equal(large.fps,30);
            DisplayProfile small=DisplayProfile.choose(1024,600,0,(w,h,fps)->"fixture");check(small.width<=1024&&small.height<=600);
        });
        test("Unsupported tablet profiles fail before changing the phone",()->{
            rejects(()->DisplayProfile.choose(0,800,0,(w,h,fps)->"fixture"));
            rejects(()->DisplayProfile.choose(1920,1200,0,(w,h,fps)->null));
            rejects(()->DisplayProfile.choose(100,100,0,(w,h,fps)->"fixture"));
        });
        test("Reconnect requires opt-in and the same identified phone; manual stop cancels it",()->{
            ReconnectPolicy r=new ReconnectPolicy();
            r.displayed(null,true);check(!r.waiting()&&!r.matches(null));
            r.displayed("phone-a",false);check(!r.beginAttempt());
            r.displayed("phone-a",true);check(r.waiting()&&r.matches("phone-a"));
            check(!r.matches("phone-b")&&!r.matches(null));
            check(r.beginAttempt());r.cancel();check(!r.waiting()&&!r.beginAttempt());
        });
        test("Failed reconnects back off, stop after three attempts and reset on display",()->{
            ReconnectPolicy r=new ReconnectPolicy();
            r.displayed("phone",true);equal(r.delayMs(),1000);
            for(int i=1;i<=3;i++){check(r.beginAttempt());equal(r.delayMs(),1000*(i+1));}
            check(!r.beginAttempt()&&!r.waiting());
            r.displayed("phone",true);equal(r.delayMs(),1000);check(r.beginAttempt());
        });
        test("Custom 120 FPS preserves exact resolution, DPI and bitrate",()->{
            DisplayProfile d=DisplayProfile.custom(1920,1080,150,120,60,
                    (w,h,fps)->w==1920&&h==1080&&fps==120?"hardware":null);
            equal(d.width,1920);equal(d.height,1080);equal(d.dpi,150);equal(d.fps,120);
            equal(d.bitRate,60000000);equal(d.decoder,"hardware");
            equal(DisplayProfile.custom(2560,1600,200,90,25,(w,h,f)->"decoder").fps,90);
        });
        test("Custom mode rejects invalid inputs and unsupported rates without silent downgrade",()->{
            DisplayProfile.DecoderSupport support=(w,h,f)->f<=60?"decoder":null;
            rejects(()->DisplayProfile.custom(1921,1080,150,60,12,support));
            rejects(()->DisplayProfile.custom(1920,1080,10,60,12,support));
            rejects(()->DisplayProfile.custom(1920,1080,150,55,12,support));
            rejects(()->DisplayProfile.custom(1920,1080,150,120,12,support));
            rejects(()->DisplayProfile.custom(1920,1080,150,60,101,support));
        });
        test("Coalescing 10000 pointer moves preserves edges, ids and last positions",()->{
            ControlQueue q=new ControlQueue();
            byte[] down=ScrcpyWire.touch(0,9,1,2,1920,1080,1,0,0);
            byte[] key=ScrcpyWire.key(0,29,0,0);
            check(q.offer(down));
            for(int i=0;i<10000;i++)check(q.offer(ScrcpyWire.touch(2,i%2==0?9:15,i%1920,3,1920,1080,1,0,0)));
            equal(q.depth(),3);equal(q.merged(),9998L);
            check(q.offer(key));
            byte[] move=ScrcpyWire.touch(2,9,42,56,1920,1080,1,0,0);
            byte[] up=ScrcpyWire.touch(1,9,42,56,1920,1080,0,0,0);
            q.offer(move);q.offer(up);
            bytes(q.take(),concat(down,ScrcpyWire.touch(2,9,9998%1920,3,1920,1080,1,0,0),
                    ScrcpyWire.touch(2,15,9999%1920,3,1920,1080,1,0,0),key,move,up));
            q.close();equal(q.take(),null);
        });
        test("Non-motion overflow releases keys and fingers while the next input still works",()->{
            ControlQueue q=new ControlQueue();
            q.offer(ScrcpyWire.key(0,29,0,0));q.offer(ScrcpyWire.touch(0,4,17,19,256,256,1,0,0));
            q.offer(ScrcpyWire.keyboardReport(new byte[]{2,0,4,0,0,0,0,0}));q.take();
            for(int i=0;i<256;i++)check(q.offer(ScrcpyWire.key(0,29,i,0)));
            check(!q.offer(ScrcpyWire.key(1,29,0,0)));
            bytes(q.take(),concat(ScrcpyWire.touch(1,4,17,19,256,256,0,0,0),
                ScrcpyWire.key(1,29,0,0),ScrcpyWire.keyboardReport(new byte[8])));
            check(q.offer(ScrcpyWire.requestClipboard()));bytes(q.take(),new byte[]{8,0});q.close();
        });
        test("Concurrent fingers, mouse and held game keys cancel independently",()->{
            List<byte[]> sent=new ArrayList<>();TouchState t=new TouchState(sent::add);
            t.down(0,1,1,1920,1080);t.down(4,3,3,1920,1080);
            t.down(TouchState.MOUSE,7,8,1920,1080);
            t.down(TouchState.KEY_BASE+29,500,600,1920,1080);
            t.down(TouchState.KEY_BASE+29,500,600,1920,1080);
            t.move(4,80,90);t.up(0);t.cancelFingers();equal(t.count(),2);
            check(t.held(TouchState.MOUSE)&&t.held(TouchState.KEY_BASE+29));
            bytes(sent.get(6),ScrcpyWire.touch(1,4,80,90,1920,1080,0,0,0));
            t.release();equal(t.count(),0);equal(sent.size(),9);
            equal(TouchState.pixel(100,1920),1919);equal(TouchState.pixel(50,1080),540);
        });
        test("Ten pointer ceiling and no orphan releases",()->{
            List<byte[]> sent=new ArrayList<>();TouchState t=new TouchState(sent::add);
            for(int i=0;i<12;i++)t.down(i,1,1,100,100);
            t.up(11);t.move(11,2,2);equal(sent.size(),10);
            t.release();equal(sent.size(),20);equal(t.count(),0);
        });
        test("Clipboard get, plain copy, paste, Korean reply and invalid lengths",()->{
            bytes(ScrcpyWire.requestClipboard(),new byte[]{8,0});
            byte[] copy=ScrcpyWire.setClipboard("한글 😀",false);
            equal(copy[9],(byte)0);equal(ScrcpyWire.paste("한글 😀")[9],(byte)1);
            equal(ScrcpyWire.clipboardReply(new DataInputStream(input(Arrays.copyOfRange(copy,10,copy.length)))),"한글 😀");
            rejects(()->ScrcpyWire.clipboardReply(new DataInputStream(input(ByteBuffer.allocate(4).putInt(262145).array()))));
            rejects(()->ScrcpyWire.clipboardReply(new DataInputStream(input(new byte[]{0,0,0,3,1}))));
        });
        try(Peer peer=new Peer()){
            peer.adb.connect(3000);
            test("Synthetic USB peer authenticates then runs shell",()->{equal(peer.authSteps.get(),2);equal(peer.adb.shell("fixture"),"synthetic result");});
            test("ADB multiplexing and ACK flow control split large writes",()->{
                byte[] payload=new byte[9001];new Random(4).nextBytes(payload);
                try(AdbConnection.Stream a=peer.adb.open("echo:" );AdbConnection.Stream b=peer.adb.open("echo:")){
                    a.readTimeoutMs=2000;b.readTimeoutMs=2000;a.write(payload);b.write(utf("parallel"));bytes(AdbWire.readFully(a,payload.length),payload);bytes(AdbWire.readFully(b,8),utf("parallel"));check(peer.maxWrite.get()<=4096);
                }
            });
            test("ADB rejects a service closed before OPEN acknowledgement",()->rejects(()->peer.adb.open("missing:")));
            test("SYNC upload preserves a large binary file",()->{
                byte[] payload=new byte[100003];new Random(5).nextBytes(payload);AtomicLong progress=new AtomicLong();new AdbSync(peer.adb).push(input(payload),"/synthetic/a'한글.bin",0644,progress::set);bytes(peer.uploaded,payload);equal(peer.uploadName,"/synthetic/a'한글.bin,420");equal(progress.get(),(long)payload.length);
            });
            test("SYNC download, directory filtering and unsigned file size",()->{
                ByteArrayOutputStream out=new ByteArrayOutputStream();new AdbSync(peer.adb).pull("/valid",out,n->{});bytes(out.toByteArray(),Peer.FILE);
                List<AdbSync.Entry> items=new AdbSync(peer.adb).list("/synthetic");equal(items.size(),2);equal(items.get(0).name,"folder");check(items.get(0).directory);equal(items.get(1).size,4294967295L);equal(items.get(1).name,"한글.bin");
            });
            test("SYNC reports remote failure and rejects invalid data frames",()->{
                rejects(()->new AdbSync(peer.adb).pull("/error",new ByteArrayOutputStream(),n->{}));rejects(()->new AdbSync(peer.adb).pull("/oversized",new ByteArrayOutputStream(),n->{}));
            });
            test("Canceled transfer closes its stream and leaves the connection usable",()->{
                rejects(()->new AdbSync(peer.adb).push(input(new byte[100000]),"/synthetic/canceled",0644,n->{throw new IOException("synthetic cancel");}));equal(peer.adb.shell("fixture"),"synthetic result");
            });
            test("Cancel a blocked file read without closing ADB or losing the next file",()->{
                AdbSync transfer=new AdbSync(peer.adb);
                CompletableFuture<Boolean> read=CompletableFuture.supplyAsync(()->{
                    try{transfer.pull("/blocked",new ByteArrayOutputStream(),n->{});return false;}
                    catch(IOException cancelled){return true;}
                });
                check(peer.blocked.await(2,TimeUnit.SECONDS));
                transfer.cancel();check(read.get(2,TimeUnit.SECONDS));
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                new AdbSync(peer.adb).pull("/valid",out,n->{});bytes(out.toByteArray(),Peer.FILE);
                equal(peer.adb.shell("fixture"),"synthetic result");
            });
            test("Stalled download holds only its own ACK; parallel controls work and all bytes resume",()->{
                try(AdbConnection.Stream slow=peer.adb.open("slow:");
                    AdbConnection.Stream control=peer.adb.open("echo:")){
                    check(peer.watermark.await(5,TimeUnit.SECONDS));
                    control.readTimeoutMs=3000;slow.readTimeoutMs=3000;
                    control.write(utf("key up"));bytes(AdbWire.readFully(control,6),utf("key up"));
                    equal(peer.slowPackets.get(),128);
                    bytes(AdbWire.readFully(slow,Peer.LARGE.length),Peer.LARGE);
                    equal(peer.slowPackets.get(),Peer.LARGE.length/4096);
                }
            });
            test("Multiple uploads and downloads retain file boundaries across a failed item",()->{
                AdbSync sync=new AdbSync(peer.adb);
                for(int i=0;i<3;i++){
                    byte[] file=new byte[40000+i*1234];new Random(i).nextBytes(file);
                    sync.push(input(file),"/synthetic/"+i,0644,n->{});bytes(peer.uploaded,file);
                    if(i==1)rejects(()->sync.pull("/error",new ByteArrayOutputStream(),n->{}));
                    ByteArrayOutputStream out=new ByteArrayOutputStream();sync.pull("/valid",out,n->{});bytes(out.toByteArray(),Peer.FILE);
                }
            });
            test("USB transport closure wakes readers on open services",()->{
                AdbConnection.Stream s=peer.adb.open("silent:");AtomicInteger result=new AtomicInteger(7);
                Thread reader=new Thread(()->{try{result.set(s.read());}catch(IOException e){result.set(-2);}});reader.setDaemon(true);reader.start();
                peer.adb.close();reader.join(1000);check(!reader.isAlive());equal(result.get(),-1);
            });
            peer.verify();
        }
        System.out.println("RESULT: "+passed+" test groups passed (synthetic peer; no Android device).");
    }
    static BigInteger little(byte[] b){byte[] reverse=b.clone();for(int i=0;i<b.length;i++)reverse[i]=b[b.length-1-i];return new BigInteger(1,reverse);}
    static AdbConnection dummy(){return new AdbConnection(input(new byte[0]),new ByteArrayOutputStream(),()->{},new AdbConnection.Authenticator(){public byte[]sign(byte[] t){return new byte[256];}public byte[]publicKey(){return utf("fixture\0");}},new AdbConnection.Listener(){public void authorized(){}public void failed(IOException e){}});}

    /** Real AdbConnection/AdbSync code talks to this fragmented, ACK-driven phone simulator. */
    static final class Peer implements AutoCloseable {
        static final byte[] FILE=new byte[7007];static{new Random(8).nextBytes(FILE);}
        static final byte[] LARGE=new byte[1024*1024];static{new Random(51).nextBytes(LARGE);}
        final AtomicInteger slowPackets=new AtomicInteger();
        final CountDownLatch watermark=new CountDownLatch(1);
        final CountDownLatch blocked=new CountDownLatch(1);
        final PipedInputStream fromClient=new PipedInputStream(1024*1024),toClient=new PipedInputStream(1024*1024);
        final PipedOutputStream clientOut,serverOut;
        final AtomicInteger authSteps=new AtomicInteger(),maxWrite=new AtomicInteger();
        final AtomicReference<Throwable> problem=new AtomicReference<>();
        final AdbConnection adb;final Thread thread;final Map<Integer,Channel> channels=new HashMap<>();
        volatile boolean closed;volatile byte[] uploaded;volatile String uploadName;
        Peer()throws IOException{
            clientOut=new PipedOutputStream(fromClient);serverOut=new PipedOutputStream(toClient);
            adb=new AdbConnection(toClient,clientOut,()->{closed=true;fromClient.close();toClient.close();clientOut.close();serverOut.close();},new AdbConnection.Authenticator(){public byte[]sign(byte[] token){equal(token.length,20);return new byte[256];}public byte[]publicKey(){return utf("fixture-public-key\0");}},new AdbConnection.Listener(){public void authorized(){}public void failed(IOException e){if(!closed)problem.compareAndSet(null,e);}});
            thread=new Thread(this::run,"synthetic-phone");thread.setDaemon(true);thread.start();
        }
        void send(int command,int a,int b,byte[] data)throws IOException{
            byte[] p=packet(new AdbWire.Packet(command,a,b,data));for(int i=0;i<p.length;i+=13)serverOut.write(p,i,Math.min(13,p.length-i));serverOut.flush();
        }
        void run(){try{
            while(!closed){AdbWire.Packet p=AdbWire.read(fromClient);
                if(p.command==AdbWire.CNXN)send(AdbWire.AUTH,1,0,new byte[20]);
                else if(p.command==AdbWire.AUTH){int step=authSteps.incrementAndGet();if(step==1){equal(p.arg0,2);equal(p.data.length,256);send(AdbWire.AUTH,1,0,new byte[20]);}else{equal(p.arg0,3);send(AdbWire.CNXN,0x01000000,4096,AdbWire.utf8z("device::"));}}
                else if(p.command==AdbWire.OPEN){String service=new String(p.data,0,p.data.length-1,StandardCharsets.UTF_8);if(service.equals("missing:")){send(AdbWire.CLSE,0,p.arg0,null);continue;}Channel c=new Channel(p.arg0,service);channels.put(p.arg0,c);send(AdbWire.OKAY,c.remote,c.local,null);if(service.startsWith("shell:")){c.enqueue(utf("synthetic result\n"));c.endAfter=true;c.emit();}
                    if(service.equals("slow:")){
                        for(int i=0;i<LARGE.length;i+=4096)c.pending.add(Arrays.copyOfRange(LARGE,i,i+4096));
                        c.emit();
                    }
                }
                else if(p.command==AdbWire.WRTE){Channel c=channels.get(p.arg0);check(c!=null);maxWrite.accumulateAndGet(p.data.length,Math::max);send(AdbWire.OKAY,c.remote,c.local,null);c.receive(p.data);}
                else if(p.command==AdbWire.OKAY){Channel c=channels.get(p.arg0);if(c!=null){c.inFlight=false;c.emit();}}
                else if(p.command==AdbWire.CLSE){Channel c=channels.remove(p.arg0);if(c!=null&&!c.ended)send(AdbWire.CLSE,c.remote,c.local,null);}
                else throw new AssertionError("unknown peer command");
            }
        }catch(Throwable e){if(!closed)problem.compareAndSet(null,e);}}
        void verify(){if(problem.get()!=null)throw new AssertionError("synthetic peer",problem.get());}
        @Override public void close()throws Exception{adb.close();thread.join(1000);verify();}
        final class Channel {
            final int local,remote;final String service;boolean inFlight,endAfter,ended;
            final Queue<byte[]> pending=new ArrayDeque<>();byte[] buffer=new byte[0];final ByteArrayOutputStream file=new ByteArrayOutputStream();
            Channel(int id,String service){local=id;remote=id+100;this.service=service;}
            void enqueue(byte[] b){for(int i=0;i<b.length;i+=1000)pending.add(Arrays.copyOfRange(b,i,Math.min(i+1000,b.length)));}
            void emit()throws IOException{
                if(inFlight||ended)return;
                if(!pending.isEmpty()){
                    inFlight=true;
                    if(service.equals("slow:")&&slowPackets.incrementAndGet()==128)watermark.countDown();
                    send(AdbWire.WRTE,remote,local,pending.remove());
                }else if(endAfter){ended=true;send(AdbWire.CLSE,remote,local,null);}
            }
            void receive(byte[] data)throws IOException{
                if(service.equals("echo:")){enqueue(data);emit();return;}
                check(service.equals("sync:"));buffer=concat(buffer,data);
                while(buffer.length>=8){ByteBuffer b=ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN);int id=b.getInt(),len=b.getInt();boolean done=id==AdbWire.command("DONE");int need=done?8:8+len;if(buffer.length<need)return;byte[] body=Arrays.copyOfRange(buffer,8,need);buffer=Arrays.copyOfRange(buffer,need,buffer.length);
                    if(id==AdbWire.command("SEND"))uploadName=new String(body,StandardCharsets.UTF_8);
                    else if(id==AdbWire.command("DATA"))file.write(body);
                    else if(done){uploaded=file.toByteArray();enqueue(sync("OKAY",new byte[0]));}
                    else if(id==AdbWire.command("RECV")){
                        String path=new String(body,StandardCharsets.UTF_8);
                        if(path.equals("/blocked")){blocked.countDown();return;}
                        if(path.equals("/error"))enqueue(sync("FAIL",utf("synthetic denial")));
                        else if(path.equals("/oversized"))enqueue(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(AdbWire.command("DATA")).putInt(65537).array());
                        else enqueue(concat(sync("DATA",FILE),sync("DONE",new byte[0])));
                    }else if(id==AdbWire.command("LIST"))enqueue(concat(dent("..",0040755,0),dent("bad/name",0100644,3),dent("한글.bin",0100644,-1),dent("folder",0040755,0),ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(AdbWire.command("DONE")).array()));
                    else throw new AssertionError("unknown sync command");
                    emit();
                }
            }
        }
    }
}
