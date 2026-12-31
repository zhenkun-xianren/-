package com.sr71.bootorientation;

/** Never touch device settings until the operator has explicitly saved a valid target. */
final class RotationPolicy {
    enum Result { OFF, DENIED, UNCHANGED, APPLIED, FAILED }

    interface Display {
        boolean allowed();
        int quarter();
        int autoRotate();
        boolean setQuarter(int value);
        boolean setAutoRotate(int value);
    }

    static boolean valid(int target) { return target>=0 && target<4; }

    static Result apply(int target, Display display) {
        if (!valid(target)) return Result.OFF;
        int prior=-1, automatic=-1;
        boolean wroteAngle=false, wroteAuto=false;
        try {
            if (!display.allowed()) return Result.DENIED;
            prior=display.quarter();
            automatic=display.autoRotate();
            if (!valid(prior) || (automatic!=0 && automatic!=1)) return Result.FAILED;
            if (prior==target && automatic==0) return Result.UNCHANGED;
            if (prior!=target) {
                wroteAngle=display.setQuarter(target);
                if (!wroteAngle) return Result.FAILED;
            }
            if (automatic!=0) wroteAuto=display.setAutoRotate(0);
            if ((automatic==0 || wroteAuto) && display.quarter()==target && display.autoRotate()==0)
                return Result.APPLIED;
        } catch (RuntimeException ignored) {
            // Settings providers and permissions can be unavailable early during startup.
        }
        try {
            if (wroteAuto && display.autoRotate()==0) display.setAutoRotate(automatic);
            if (wroteAngle && display.quarter()==target) display.setQuarter(prior);
        } catch (RuntimeException ignored) { }
        return Result.FAILED;
    }
}
