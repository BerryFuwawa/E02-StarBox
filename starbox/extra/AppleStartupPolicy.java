// SPDX-License-Identifier: GPL-3.0-only
package com.e02.starbox.preview;

/** Independent of the DLNA stop flag; explicit stop always wins in this boot. */
public final class AppleStartupPolicy {
 public enum Action { NONE, RESTORE, AUTO }
 public static Action choose(boolean accepted,boolean runningAllowed,boolean autoStart,boolean requested,
                             String boot,String activeBoot,String stoppedBoot,String attemptedBoot){
  if(!accepted||!runningAllowed||boot==null||boot.isEmpty()||"unknown".equals(boot)||boot.equals(stoppedBoot))return Action.NONE;
  if(requested&&boot.equals(activeBoot))return Action.RESTORE;
  return autoStart&&!boot.equals(attemptedBoot)?Action.AUTO:Action.NONE;
 }
 private AppleStartupPolicy(){}
}
