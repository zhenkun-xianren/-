import com.sr71.radar.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Read only. Report direction availability separately from immutable alarm parity. */
public class DriveReplay {
    static final Pattern frame = Pattern.compile("\\(([0-9.]+)\\)\\s+\\w+\\s+6([1-4])([AB])#([0-9a-fA-F]{16})");
    public static void main(String[] args) throws Exception {
        Path run=Paths.get(args[0]);
        int n=0;
        try(var out=Files.newBufferedWriter(run.resolve("directions.csv"))){
            out.write("log,unknown,forward,reverse,left,right\n");
            for(String path:Files.readAllLines(run.resolve("logs.txt"))){
                var board=new BoardObservation();
                var lanes=new DistanceCycles[5];
                for(int i=1;i<=4;i++)lanes[i]=new DistanceCycles();
                var estimator=new DriveRadar();
                int[] counts=new int[5];
                long tick=-1;
                try(var rows=Files.newBufferedReader(Paths.get(path))){
                    for(String row;(row=rows.readLine())!=null;){
                        var m=frame.matcher(row);
                        if(!m.matches())continue;
                        long now=Math.round(Double.parseDouble(m.group(1))*1000);
                        if(tick<0 || now-tick>3000)tick=now;
                        while(tick<now){
                            int sign=estimator.observe(board.snapshot(tick));
                            if(sign<0 || sign>2)throw new AssertionError("Invalid sign");
                            counts[sign]++;
                            if(sign!=0 && estimator.getTurn()!=0)counts[2+estimator.getTurn()]++;
                            tick+=100;
                        }
                        int sid=Integer.parseInt(m.group(2));
                        boolean header=m.group(3).equals("A");
                        var data=HexFormat.of().parseHex(m.group(4));
                        var lane=lanes[sid];
                        if(header)lane.start(Sr71Protocol.INSTANCE.parseObjStatus(data),now);
                        else lane.add(Sr71Protocol.INSTANCE.parseObjGeneral(data),now);
                        board.accept(sid,header?"OBJ_STATUS":"OBJ_GENERAL",data,lane.getSample());
                    }
                }
                if(tick<0)throw new AssertionError("Unrecognized input");
                out.write(Integer.toString(++n));
                for(int count:counts)out.write(","+count);
                out.newLine();
            }
        }
        System.out.println("Direction replay: "+n+" unique field logs (radar only)");
    }
}
