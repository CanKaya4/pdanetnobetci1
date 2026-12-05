namespace TetherMax;

internal enum UsbRecoveryObservation { Healthy, Interrupted, Waiting, Restored, Expired }

// Recovers only the existing user-started session and its owned ADB forwards.
// This policy never authorizes a new helper, elevation, driver or route change.
internal sealed class UsbSessionRecovery {
    public const long GraceMilliseconds=60000;
    long missingSince=-1,nextRepair;
    int failedRepairs;
    bool expired;
    public bool Pending=>missingSince>=0&&!expired;
    public void Reset(){missingSince=-1;nextRepair=0;failedRepairs=0;expired=false;}
    public UsbRecoveryObservation Observe(long now,bool phonePresent,bool channelsPresent) {
        if(phonePresent&&channelsPresent){bool restored=missingSince>=0;Reset();return restored?UsbRecoveryObservation.Restored:UsbRecoveryObservation.Healthy;}
        if(missingSince<0){missingSince=now;return UsbRecoveryObservation.Interrupted;}
        if(!expired&&(now<missingSince||now-missingSince>=GraceMilliseconds)){expired=true;return UsbRecoveryObservation.Expired;}
        return UsbRecoveryObservation.Waiting;
    }
    public bool TryRepair(long now) {
        if(expired||now<0||now<nextRepair||(missingSince>=0&&(now<missingSince||now-missingSince>=GraceMilliseconds)))return false;
        nextRepair=now+2000;return true;
    }
    public void RepairFailed(long now) {
        failedRepairs=Math.Min(5,failedRepairs+1);
        nextRepair=now+Math.Min(30000,2000L<<failedRepairs);
    }
}
