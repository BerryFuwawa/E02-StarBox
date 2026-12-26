package com.e02.starbox.preview;
/** Session-local health and sampling gate. No audio content or device calls. */
public final class AudioHealth {
 public static final long WARMUP_MS=2000,STABLE_TIMESTAMP_MS=10000,HEALTH_MS=1000;
 private long started,lastDisruption,lastSupplyDisruption,lastTimestamp=-10000,lastInFrame=-1,lastOutFrame=-1,lastInTime=-1,lastOutTime=-1;private int previousUnderruns=-1;private boolean stopped;
 private long lastCaptureDisruption;
 public long stableUnderruns,disruptions,uniquePairs;
 public AudioHealth(long now){started=lastDisruption=lastSupplyDisruption=lastCaptureDisruption=now;}
 public boolean update(long now,int underruns,boolean captureOrRouteInterrupted){if(stopped)return false;if(captureOrRouteInterrupted)lastCaptureDisruption=now;boolean changed=captureOrRouteInterrupted;if(underruns>=0){if(previousUnderruns>=0&&underruns>previousUnderruns){if(now-started>=WARMUP_MS)stableUnderruns+=underruns-previousUnderruns;changed=true;}if(previousUnderruns>=0&&underruns<previousUnderruns)changed=true;previousUnderruns=underruns;}if(changed){lastSupplyDisruption=now;invalidate(now);}return changed;}
 public void invalidate(long now){lastDisruption=now;lastTimestamp=-10000;lastInFrame=lastOutFrame=lastInTime=lastOutTime=-1;disruptions++;}
 public String phase(long now){return stopped?"STOPPED":now-started<WARMUP_MS?"STARTING":now-lastDisruption<WARMUP_MS?"WARMUP":"STABLE";}
 public boolean timestampDue(long now){return !stopped&&now-lastTimestamp>=("STABLE".equals(phase(now))?STABLE_TIMESTAMP_MS:1000);}
 public void timestampAttempt(long now){lastTimestamp=now;}
 public boolean stableSupply(long now){return !stopped&&now-lastSupplyDisruption>=WARMUP_MS;}
 public boolean stableCapture(long now){return !stopped&&now-lastCaptureDisruption>=WARMUP_MS;}
 public boolean accept(long now,long inf,long intm,long outf,long outtm){if(!"STABLE".equals(phase(now))||inf<0||outf<0||intm<=0||outtm<=0)return false;if(inf==lastInFrame&&intm==lastInTime||outf==lastOutFrame&&outtm==lastOutTime)return false;if(lastInFrame>=0&&(inf<lastInFrame||outf<lastOutFrame||intm<=lastInTime||outtm<=lastOutTime)){invalidate(now);return false;}lastInFrame=inf;lastOutFrame=outf;lastInTime=intm;lastOutTime=outtm;uniquePairs++;return true;}
 public boolean standardQualified(long now){return !stopped&&now-started>=60000&&now-lastSupplyDisruption>=60000&&stableUnderruns==0;}
 public void stop(){stopped=true;}
}
