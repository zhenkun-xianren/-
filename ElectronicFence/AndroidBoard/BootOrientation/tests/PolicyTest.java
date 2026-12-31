package com.sr71.bootorientation;

public final class PolicyTest implements RotationPolicy.Display {
    int q, auto, writes;
    boolean permitted=true, reject, failSecond, throwsRead;
    public boolean allowed() { return permitted; }
    public int quarter() { if(throwsRead) throw new SecurityException(); return q; }
    public int autoRotate() { return auto; }
    public boolean setQuarter(int value) { writes++; if(reject) return false; q=value; return true; }
    public boolean setAutoRotate(int value) { writes++; if(failSecond) return false; auto=value; return true; }
    static int count;
    static void check(boolean test) { if(!test) throw new AssertionError("case "+count); count++; }

    public static void main(String[] args) {
        for(int old=0;old<4;old++) for(int target=0;target<4;target++) for(int auto=0;auto<=1;auto++) {
            PolicyTest p=new PolicyTest(); p.q=old; p.auto=auto;
            RotationPolicy.Result r=RotationPolicy.apply(target,p);
            check(p.q==target && p.auto==0 && r==(old==target && auto==0?RotationPolicy.Result.UNCHANGED:RotationPolicy.Result.APPLIED));
            int n=p.writes;
            check(RotationPolicy.apply(target,p)==RotationPolicy.Result.UNCHANGED && p.writes==n);
        }
        PolicyTest p=new PolicyTest();
        check(RotationPolicy.apply(-1,p)==RotationPolicy.Result.OFF && p.writes==0);
        check(RotationPolicy.apply(4,p)==RotationPolicy.Result.OFF && p.writes==0);
        p.permitted=false;
        check(RotationPolicy.apply(3,p)==RotationPolicy.Result.DENIED && p.writes==0);
        p.permitted=true; p.reject=true;
        check(RotationPolicy.apply(3,p)==RotationPolicy.Result.FAILED && p.q==0);
        p.reject=false; p.failSecond=true; p.auto=1;
        check(RotationPolicy.apply(3,p)==RotationPolicy.Result.FAILED && p.q==0 && p.auto==1);
        p.throwsRead=true;
        check(RotationPolicy.apply(3,p)==RotationPolicy.Result.FAILED);
        System.out.println("Policy checks passed: "+count);
    }
}
