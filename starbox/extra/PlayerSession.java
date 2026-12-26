package com.e02.starbox.preview;
import android.content.*;import android.media.*;import android.media.session.*;import android.view.KeyEvent;
/** Standard Android media controls, active only while this player is visible. */
public final class PlayerSession implements AutoCloseable {
 private final Context context;private final ReceiverPlayer player;private MediaSession session;private boolean visible;
 interface Action{void run()throws Exception;}
 public PlayerSession(Context c,ReceiverPlayer p){context=c;player=p;}
 private void act(Action a){if(!visible||session==null||!session.isActive())return;try{a.run();}catch(Exception ignored){}}
 public void visible(boolean value){visible=value;sync();}
 public void sync(){String state=player.state();boolean ready=state.equals("PLAYING")||state.equals("PAUSED_PLAYBACK");
  // P145 can keep routing buttons to an inactive session until it is released.
  if(!visible||!ready){close();return;}
  if(session==null){session=new MediaSession(context,"E02StarboxVideo");session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS|MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);session.setMediaButtonReceiver(null);session.setCallback(new MediaSession.Callback(){public void onPlay(){act(()->player.play());}public void onPause(){act(()->player.pause());}public void onStop(){act(()->player.stop());}public void onSeekTo(long position){act(()->{if(player.duration()>0)player.seek(Math.min(player.duration(),Math.max(0,position)));});}public boolean onMediaButtonEvent(Intent i){KeyEvent e=i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);if(e!=null&&(e.getKeyCode()==KeyEvent.KEYCODE_DPAD_CENTER||e.getKeyCode()==KeyEvent.KEYCODE_ENTER)){if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0)act(()->{if(player.state().equals("PLAYING"))player.pause();else player.play();});return true;}return super.onMediaButtonEvent(i);}},new android.os.Handler(android.os.Looper.getMainLooper()));}
  int value=state.equals("PLAYING")?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED;
  long actions=PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_STOP;if(player.duration()>0)actions|=PlaybackState.ACTION_SEEK_TO;
  session.setPlaybackState(new PlaybackState.Builder().setActions(actions).setState(value,player.position(),value==PlaybackState.STATE_PLAYING?1f:0f).build());session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,"E02星匣 · 视频投送").putLong(MediaMetadata.METADATA_KEY_DURATION,player.duration()).build());session.setActive(true);
 }
 public void close(){if(session!=null){session.setCallback(null);session.setActive(false);session.release();session=null;}}
}
