import com.sr71.mobile.FrameReader;
import com.sr71.radar.BoardObservation;
import com.sr71.radar.RadarDebugLink;
import com.sr71.diagnostics.SourceWire;
import java.io.*;
import java.net.*;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

public class PhoneLoopback {
    private static void check(boolean ok) { if(!ok)throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        Inet4Address host=(Inet4Address)InetAddress.getByName("127.0.0.1");
        try(var link=new RadarDebugLink(()->host,()->1001L,0)){
            link.setObservations(new BoardObservation());
            link.start();
            for(int j=0;j<100 && link.getLocalPort()<=0;j++)Thread.sleep(20);
            check(link.getLocalPort()>0);
            for(int mode=0;mode<=3;mode++){
                // Each scenario starts with the board checkbox explicitly cleared.
                link.getFeed().allow(false);
                try(Socket client=new Socket(host,link.getLocalPort())){
                    client.setSoTimeout(2500);
                    var src=new DataInputStream(client.getInputStream());
                    var out=client.getOutputStream();
                    var reader=new FrameReader();
                    check(reader.login(src,out,link.getCode()));
                    if(mode>=1)reader.requestLabels(out);
                    if(mode>=2){
                        link.getFeed().status(1000,true,3,4,2);
                        if(mode==3)out.write(SourceWire.PAUSE);
                        out.write(SourceWire.STATUS);
                        out.write(SourceWire.PREVIEW);
                        out.flush();
                    }
                    boolean ok=false;
                    for(int j=0;j<12;j++){
                        var frame=reader.read(src,j*100L);
                        check(!frame.getDemo());
                        var meta=frame.getSources();
                        if(mode==0)ok=meta==null && frame.getBoardHold()==null;
                        if(mode==1)ok=meta==null && frame.getBoardHold()!=null;
                        if(mode>=2 && meta!=null){
                            check((meta.getDrive()!=null)==(mode==3));
                            check(meta.getRadarAlarm()==4 && meta.getCameraAlarm()==2 && !meta.getAllowed());
                            link.getFeed().allow(true);
                            for(int i=0;i<8;i++) {
                                var next=reader.read(src,1500L+i*100L).getSources();
                                if(next.getAllowed() && (mode!=3 || next.getDrive().getSubscribed()==1)){ok=true;break;}
                            }
                            out.write(SourceWire.PAUSE);
                            out.flush();
                        }
                        if(ok)break;
                    }
                    check(ok);
                }
                Thread.sleep(400);
                System.out.println("PASS direct link protocol "+mode);
            }
        }
        // In-memory JPEG fixture through the real wire writer and phone decoder.
        byte[] nonce=new byte[16];
        String pin=java.util.UUID.randomUUID().toString();
        var bytes=new ByteArrayOutputStream();
        var packet=new DataOutputStream(bytes);
        packet.write(nonce);packet.writeByte(0x71);
        var picture=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(512,288,BufferedImage.TYPE_INT_RGB),"jpg",picture);
        var writer=new SourceWire(pin,nonce);
        for(int i=0;i<100;i++){
            var img=new SourceWire.View(1,125,picture.toByteArray());
            var drive=new SourceWire.Drive(2,2,2,2,1,1,1,1);
            writer.write(packet,new SourceWire.State(true,3,2,1,true,img,img,drive));
            packet.writeByte(2);packet.writeByte(255);packet.write(new byte[8]);
        }
        var data=new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        var phone=new FrameReader();
        check(phone.login(data,new ByteArrayOutputStream(),pin));
        for(int i=0;i<100;i++){
            var src=phone.read(data,i*100L).getSources();
            check(src.getFront().getPeople()==1);
            check(src.getDrive().getDirection()==2);
            check(java.util.Arrays.equals(src.getRear().getImage(),picture.toByteArray()));
            check(ImageIO.read(new ByteArrayInputStream(src.getFront().getImage())).getWidth()==512);
        }
        check(data.available()==0);
        System.out.println("PASS 100 dual JPEG + labelled radar packets");
    }
}
