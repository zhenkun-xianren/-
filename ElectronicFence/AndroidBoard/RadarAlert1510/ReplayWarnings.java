import com.sr71.radar.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Offline-only replay. Derive an independent expected request for each complete cycle,
 * including empty cycles. This checks alarm logic, not whether a radar label is true. */
public class ReplayWarnings {
    static void check(boolean ok,String why) {
        if (!ok) throw new AssertionError(why);
    }
    public static void main(String[] args) throws Exception {
        int sid=Integer.parseInt(args[1]);
        check(sid>=1 && sid<=4,"sensor");
        var pattern=Pattern.compile("\\(([0-9.]+)\\)\\s+\\w+\\s+6"+sid+"([AB])#([0-9a-fA-F]{16})");
        var assembler=new DistanceCycles();
        var observation=new BoardObservation();
        var radar=Sr71Protocol.INSTANCE;
        var people=new TargetSelection(true,false);
        var both=new TargetSelection(true,true);
        var objects=new TargetSelection(false,true);
        var onlyTimer=new PersonWarningWindow();
        var mixedTimer=new PersonWarningWindow();
        var limits=new DistanceLimits(30,50);
        long last=-1, start=-1;
        int cycles=0, targets=0, persons=0, inner=0, held=0, simultaneous=0;
        try(var input=Files.newBufferedReader(Path.of(args[0]));
            var audit=Files.newBufferedWriter(Path.of(args[2]))) {
            audit.write("ms,cycle,peopleInRange,innerPeople,peopleOnly,held,both,objectsOnly,peopleOnlyPpiMask\n");
            int seq=0;
            for(String line; (line=input.readLine())!=null;) {
                var m=pattern.matcher(line);
                if(!m.matches())continue;
                long time=Math.round(Double.parseDouble(m.group(1))*1000);
                if(start<0)start=time;
                var bytes=HexFormat.of().parseHex(m.group(3));
                var old=assembler.getSample();
                boolean header=m.group(2).equals("A");
                if(header) {
                    var status=radar.parseObjStatus(bytes);
                    seq=status.getMeasCount();
                    assembler.start(status,time);
                } else assembler.add(radar.parseObjGeneral(bytes),time);
                var sample=assembler.getSample();
                observation.accept(sid,header?"OBJ_STATUS":"OBJ_GENERAL",bytes,sample);
                if(sample==null || sample==old)continue;
                cycles++;
                var frame=sample.getFrame();
                var shown=observation.labels(sid,frame);
                onlyTimer.observe(sample,shown,limits,people);
                mixedTimer.observe(sample,shown,limits,both);
                var p=limits.evaluate(frame,people,true,shown);
                var all=limits.evaluate(frame,both,true,shown);
                var o=limits.evaluate(frame,objects,true,shown);
                int seen=0,near=0,other=0,baseObjects=0;
                for(var t:frame.getTargets()) {
                    targets++;
                    int id=t.getObjId();
                    double d=Math.hypot(t.getDistLong(),t.getDistLat());
                    int zone=d<=3.00000001 ? 3 : d<=5.00000001 ? 2 : 0;
                    boolean person=Sr71Analysis.LABEL_PERSON.equals(shown.get(id).getFirst());
                    boolean base=Sr71Analysis.LABEL_PERSON.equals(frame.getLabels().get(id).getFirst());
                    int wanted=person && zone>0 ? 2 : 0;
                    check(p.getLevels().getOrDefault(id,0)==wanted,"person distance or brake");
                    check(all.getLevels().getOrDefault(id,0)==(person?wanted:zone),"mixed requests");
                    check(o.getLevels().getOrDefault(id,0)==(base?0:zone),"object-only selection");
                    if(!base)baseObjects=Math.max(baseObjects,zone);
                    if(person && zone>0){seen++;if(zone==3)near++;}
                    if(!person)other=Math.max(other,zone);
                }
                persons+=seen;
                inner+=near;
                if(seen>0)last=time;
                int expected=(last>=0 && time-last<5000) ? 2 : 0;
                var out=onlyTimer.apply(time,true,people,p);
                var combined=mixedTimer.apply(time,true,both,all);
                check(out.getLevel()==expected && out.getLevels().size()==seen,"timer or phantom target");
                check(combined.getLevel()==Math.max(expected,other),"independent object request");
                check(o.getLevel()==baseObjects,"original object decision");
                int mask=PpiProtocol.INSTANCE.maskForAlarm(out.getLevel());
                check(mask==(expected==2?3:2),"person-only brake bit");
                int delay=(seen==0 && expected==2)?1:0;
                held+=delay;
                if(expected==2 && other==3)simultaneous++;
                audit.write((time-start)+","+seq+","+seen+","+near+","+out.getLevel()+","+delay+","+
                    combined.getLevel()+","+o.getLevel()+","+mask+"\n");
            }
        }
        check(cycles>0 && targets>0,"no evidence");
        System.out.println(cycles+","+targets+","+persons+","+inner+","+held+","+simultaneous);
    }
}
