import com.sr71.radar.*;
import com.sr71.observer.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Run the same snapshot projections as the review pane. All directions from
 * one log share a clock. Offline, no UI, device handles or physical output. */
public class ReplayMotion {
    public static void main(String[] args) throws Exception {
        var pattern=Pattern.compile("\\(([0-9.]+)\\)\\s+\\w+\\s+6([1-4])([AB])#([0-9a-fA-F]{16})");
        var radar=Sr71Protocol.INSTANCE;
        var assembly=new DistanceCycles[5];
        for(int i=1;i<=4;i++) assembly[i]=new DistanceCycles();
        var board=new BoardObservation();
        var estimators=new MotionEstimator[]{new MotionEstimator(),new MotionEstimator(),new MotionEstimator()};
        long start=-1;
        long[] next=new long[3];
        int shots=0,active=0,complete=0,multi=0;
        try (var log=Files.newBufferedReader(Path.of(args[0]));
             var out=Files.newBufferedWriter(Path.of(args[1]))) {
            out.write("ms,phase,online,complete,status,votes,tracks,yaw_rad_s,outputs\n");
            for(String line;(line=log.readLine())!=null;) {
                var m=pattern.matcher(line);
                if(!m.matches()) continue;
                long time=Math.round(Double.parseDouble(m.group(1))*1000);
                if(start<0) {
                    start=time;
                    for(int k=0;k<3;k++) next[k]=start+33*k;
                }
                for(int k=0;k<3;k++) {
                    if(time-next[k]>10000) next[k]=time-300+33*k;
                    while(next[k]<time) {
                        long at=next[k];
                        next[k]+=100;
                        var raw=board.snapshot(at);
                        var before=raw.packet();
                        var result=estimators[k].compare(raw);
                        if(!Arrays.equals(before,result.packet()) || raw.getMotion()!=null ||
                            raw.getSamples()!=result.getSamples()) throw new AssertionError("Modified sample");
                        var view=result.getMotion();
                        int targets=view.getEstimates().values().stream().mapToInt(Map::size).sum();
                        if(!view.getActive() && targets!=0) throw new AssertionError("Inactive with labels");
                        if(view.getActive() && view.getOffsets().size()<3) throw new AssertionError("Few lanes");
                        for(var lane:view.getEstimates().entrySet()) {
                            var sample=raw.getSamples().get(lane.getKey());
                            if(sample==null || at-sample.getTime()>200) throw new AssertionError("Stale");
                            for(int id:lane.getValue().keySet()) {
                                if(sample.getHits().stream().noneMatch(x -> x.getId()==id))
                                    throw new AssertionError("Phantom target");
                            }
                        }
                        shots++;
                        if(raw.getSamples().size()>=3) multi++;
                        if(view.getActive()) active++;
                        out.write((at-start)+","+k+","+raw.getSamples().size()+","+complete+","+
                            view.getStatus()+","+view.getOffsets().size()+","+view.getSupport()+","+
                            (view.getActive()?view.getYaw():"")+","+targets+"\n");
                    }
                }
                int sid=Integer.parseInt(m.group(2));
                boolean header=m.group(3).equals("A");
                var bytes=HexFormat.of().parseHex(m.group(4));
                var c=assembly[sid];
                var before=c.getSample();
                if(header) c.start(radar.parseObjStatus(bytes),time);
                else c.add(radar.parseObjGeneral(bytes),time);
                board.accept(sid,header?"OBJ_STATUS":"OBJ_GENERAL",bytes,c.getSample());
                if(c.getSample()!=before && c.getSample()!=null) complete++;
            }
        }
        if(complete==0 || shots==0) throw new AssertionError("No usable recording");
        System.out.println(complete+","+shots+","+multi+","+active);
    }
}
