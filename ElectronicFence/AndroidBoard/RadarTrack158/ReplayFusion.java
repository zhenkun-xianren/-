import com.sr71.radar.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Desktop-only replay of candump -L. No network, CAN driver or Android device required. */
public class ReplayFusion {
    public static void main(String[] args) throws Exception {
        int sid = Integer.parseInt(args[1]);
        if (sid < 1 || sid > 4) throw new IllegalArgumentException("sensor 1..4");
        Pattern p = Pattern.compile("\\(([0-9.]+)\\)\\s+\\w+\\s+6" + sid + "([AB])#([0-9a-fA-F]{16})");
        DistanceCycles c = new DistanceCycles();
        BoardObservation review = new BoardObservation();
        Sr71Protocol radar = Sr71Protocol.INSTANCE;
        long start = -1;
        int seq = 0, total = 0, accepted = 0, moving = 0, shown = 0, count = 0;
        System.out.println("ms,cycle,id,x,y,vx,vy,dyn,original,display,rcs");
        try (BufferedReader f = Files.newBufferedReader(Path.of(args[0]))) {
            for (String row; (row=f.readLine()) != null;) {
                Matcher m = p.matcher(row);
                if (!m.matches()) continue;
                long now = Math.round(Double.parseDouble(m.group(1))*1000);
                if (start < 0) start = now;
                byte[] data = HexFormat.of().parseHex(m.group(3));
                DistanceCycles.Sample before = c.getSample();
                boolean header = m.group(2).equals("A");
                if (header) {
                    var h = radar.parseObjStatus(data);
                    seq = h.getMeasCount();
                    total++;
                    c.start(h,now);
                } else c.add(radar.parseObjGeneral(data),now);
                var s = c.getSample();
                review.accept(sid,header?"OBJ_STATUS":"OBJ_GENERAL",data,s);
                if (s == null || s == before) continue;
                accepted++;
                var frame = s.getFrame();
                var labels = review.labels(sid,frame);
                if (frame.getTargets().isEmpty()) System.out.println((now-start)+","+seq+",-1,,,,,,,,");
                for (var t : frame.getTargets()) {
                    int id = t.getObjId();
                    String a = frame.getLabels().get(id).getFirst();
                    String b = labels.get(id).getFirst();
                    if(review.returnedIds(sid,frame).contains(id)) b += "·重现";
                    else if (b.equals("疑似人") && !a.equals(b))
                        b+=review.motionIds(sid,frame).contains(id)?"·位移":"·停留";
                    if (a.equals(Sr71Analysis.LABEL_PERSON)) moving++;
                    if (b.startsWith(Sr71Analysis.LABEL_PERSON)) shown++;
                    count++;
                    System.out.printf(Locale.ROOT,"%d,%d,%d,%.1f,%.1f,%.2f,%.2f,%d,%s,%s,%.1f%n",
                        now-start,seq,id,t.getDistLat(),t.getDistLong(),t.getVrelLat(),t.getVrelLong(),t.getDynProp(),a,b,t.getRcs());
                }
            }
        }
        System.err.printf("S%d complete %d/%d, targets %d, base %d, display %d%n",sid,accepted,total,count,moving,shown);
    }
}
