package com.e02.starbox.preview;
/** A single field's compare-and-restore transaction. Device I/O and journal stay off UI. */
public final class VehicleControlLease {
 public interface Port {int read()throws Exception;void write(int value)throws Exception;}
 public interface Journal {void save(int original,int expected,boolean changed)throws Exception;void clear()throws Exception;}
 private final Port port;private final Journal journal;private final int min,max;private final int original;private int expected;private boolean changed,closed;
 public VehicleControlLease(Port port,Journal journal,int min,int max)throws Exception{if(min>max)throw new IllegalArgumentException("无效范围");this.port=port;this.journal=journal;this.min=min;this.max=max;original=expected=port.read();if(original<min||original>max)throw new IllegalStateException("当前值不在已确认范围");}
 public synchronized int apply(int value)throws Exception{if(closed)throw new IllegalStateException("调节已结束");int next=Math.max(min,Math.min(max,value));int before=port.read();if(before!=expected)throw new IllegalStateException("设置已被其他操作改变，请重新进入播放器");if(next==before)return before;
  // Persist intended target before the device operation: even a lost reply remains recoverable.
  journal.save(original,next,true);expected=next;changed=true;port.write(next);int actual=port.read();if(actual!=next)throw new IllegalStateException("设置未生效，等待恢复核对");return actual;
 }
 public synchronized boolean restore()throws Exception{closed=true;if(!changed){journal.clear();return true;}int actual=port.read();if(actual==original){changed=false;journal.clear();return true;}if(actual!=expected)return false;port.write(original);if(port.read()!=original)throw new IllegalStateException("原设置尚未恢复");changed=false;journal.clear();return true;}
 public int original(){return original;}
}
