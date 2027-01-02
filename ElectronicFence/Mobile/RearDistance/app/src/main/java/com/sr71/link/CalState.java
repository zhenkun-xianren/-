package com.sr71.link;

// Immutable status shared by the board and phone. No paths, images or credentials.
public final class CalState {
    public enum Phase { OFF, READY, ASK, STEP, DELAY, TAKE, REVIEW, SAVED }
    public enum Note { OK, NOFRAME, ONLYONE, EDGES, MOVE, WEAK, POSITION, ORDER, OTHER,
        SIDES, FIT, TIMEOUT, WRITE, OLD, REJECT, ADJUST, RESTORED }
    public enum Op { GET, START, SNAP, LATER, BACK, SAVE, CANCEL }
    public static final class Command {
        public final String token;
        public final Op op;
        public final int cm;
        public Command(String token,Op op,int cm){
            if(!token.matches("[0-9a-f]{16}")||cm<0||cm>300)throw new IllegalArgumentException();
            this.token=token;this.op=op;this.cm=cm;
        }
    }
    public final String token;
    public final Phase phase;
    public final Note note;
    public final int step,progress,first,second,error;
    public CalState(String token,Phase phase,Note note,int step,int progress,int first,int second,int error){
        if (!token.matches("[0-9a-f]{16}")||step<0||step>5||progress<0||progress>15||
            first<0||first>300||second<0||second>300||error<0||error>1000)throw new IllegalArgumentException();
        this.token=token; this.phase=phase; this.note=note; this.step=step; this.progress=progress;
        this.first=first;this.second=second;this.error=error;
    }
    public boolean editing(){
        return phase==Phase.STEP||phase==Phase.DELAY||phase==Phase.TAKE||phase==Phase.REVIEW;
    }
    public String fields(){
        return token+" "+phase+" "+note+" "+step+" "+progress+" "+first+" "+second+" "+error;
    }
    public static CalState parse(String fields){
        String[] f=fields.split(" ",-1);if(f.length!=8)throw new IllegalArgumentException();
        return new CalState(f[0],Phase.valueOf(f[1]),Note.valueOf(f[2]),Integer.parseInt(f[3]),
            Integer.parseInt(f[4]),Integer.parseInt(f[5]),Integer.parseInt(f[6]),Integer.parseInt(f[7]));
    }
}
