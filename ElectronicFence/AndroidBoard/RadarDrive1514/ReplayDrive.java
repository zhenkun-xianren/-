import com.sr71.radar.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.lang.reflect.Method;
import static com.sr71.radar.Sr71Analysis.LABEL_PERSON;

/** Keep all directions on a common clock. Run against each build independently. */
public final class ReplayDrive {
    static final TargetSelection people=new TargetSelection(true,false);
    static final TargetSelection both=new TargetSelection(true,true);
    static final TargetSelection objects=new TargetSelection(false,true);
    static final DistanceLimits limits=new DistanceLimits(30,50);
    static final Pattern line=Pattern.compile("\\(([0-9.]+)\\)\\s+\\w+\\s+6([1-4])([AB])#([0-9a-fA-F]{16})");
    static void check(boolean ok) { if(!ok) throw new AssertionError("inconsistent replay"); }
    static void run(Path file,Path output,boolean candidate) throws Exception {
        Method select=candidate?BoardObservation.class.getMethod("setSelection",TargetSelection.class):null;
        BoardObservation board=new BoardObservation();
        var assembler=new DistanceCycles[5];
        var timers=new PersonWarningWindow[5];
        var mixed=new PersonWarningWindow[5];
        long[] last=new long[5];
        for(int k=1;k<=4;k++) {
            assembler[k]=new DistanceCycles();
            timers[k]=new PersonWarningWindow();
            mixed[k]=new PersonWarningWindow();
        }
        var radar=Sr71Protocol.INSTANCE;
        long start=-1; int cycles=0;
        try(var input=Files.newBufferedReader(file); var out=Files.newBufferedWriter(output)) {
            out.write("ms,sid,seq,id,raw,base,label,live,warning,mixed,objects,originalMode\n");
            for(String row;(row=input.readLine())!=null;) {
                Matcher m=line.matcher(row);
                if(!m.matches())continue;
                long now=Math.round(Double.parseDouble(m.group(1))*1000);
                if(start<0)start=now;
                int sid=Integer.parseInt(m.group(2));
                boolean header=m.group(3).equals("A");
                var bytes=HexFormat.of().parseHex(m.group(4));
                var c=assembler[sid];
                var before=c.getSample();
                if(header)c.start(radar.parseObjStatus(bytes),now);
                else c.add(radar.parseObjGeneral(bytes),now);
                var sample=c.getSample();
                board.accept(sid,header?"OBJ_STATUS":"OBJ_GENERAL",bytes,sample);
                if(sample==null || sample==before)continue;
                cycles++;
                var f=sample.getFrame();
                if(candidate)select.invoke(board,both);
                var fallback=board.labels(sid,f);
                mixed[sid].observe(sample,fallback,limits,both);
                int multi=mixed[sid].apply(now,true,both,limits.evaluate(f,both,true,fallback)).getLevel();
                if(candidate)select.invoke(board,objects);
                check(fallback.equals(board.labels(sid,f)));
                int obj=limits.evaluate(f,objects,true,fallback).getLevel();
                if(candidate)select.invoke(board,people);
                var labels=board.labels(sid,f);
                var fresh=board.snapshot(now).getSamples().get(sid);
                check(fresh!=null && fresh.getTime()==now && fresh.getHits().size()==labels.size());
                var returned=board.returnedIds(sid,f);
                var moving=board.motionIds(sid,f);
                var hit=limits.evaluate(f,people,true,labels);
                timers[sid].observe(sample,labels,limits,people);
                int warning=timers[sid].apply(now,true,people,hit).getLevel();
                boolean inside=f.getTargets().stream().anyMatch(t->t.getRange()<=5.00000001 &&
                    LABEL_PERSON.equals(labels.get(t.getObjId()).getFirst()));
                if(inside)last[sid]=now;
                check(hit.getLevel()==(inside?2:0));
                check(warning==(now-last[sid]<3000?2:0));
                String stem=(now-start)+","+sid+","+fresh.getSeq()+",";
                String end=","+hit.getLevel()+","+warning+","+multi+","+obj+",";
                if(f.getTargets().isEmpty())out.write(stem+"-1,,,"+end+"\n");
                for(var h:fresh.getHits()) {
                    int id=h.getId();
                    String base=h.getBase(), b=labels.get(id).getFirst();
                    check(b.equals(h.trial(board.getHold())));
                    if(LABEL_PERSON.equals(b)&&!b.equals(base))
                        b+=returned.contains(id)?"·重现":moving.contains(id)?"·位移":"·停留";
                    out.write(stem+id+","+HexFormat.of().formatHex(h.getRaw())+","+base+","+b+end+
                        fallback.get(id).getFirst()+"\n");
                }
            }
        }
        check(cycles>0);
    }
    public static void main(String[] args) throws Exception {
        int n=0;
        for(String name:Files.readAllLines(Path.of(args[0]))) {
            run(Path.of(name),Path.of(args[1],(++n)+".csv"),args[2].equals("new"));
        }
        System.out.println("Replayed "+n+" logs");
    }
}
