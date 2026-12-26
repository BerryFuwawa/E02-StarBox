package com.e02.starbox.preview;
import android.content.Context;import android.media.*;import android.os.*;import java.util.*;
/** One application focus request, shared by video and microphone; never changes global volume/mode. */
final class MediaAudioFocus {
 private static MediaAudioFocus instance;
 static synchronized MediaAudioFocus get(Context c){if(instance==null)instance=new MediaAudioFocus(c.getApplicationContext());return instance;}
 private final AudioManager audio;private AudioFocusRequest request;private volatile long generation;private final MediaFocusGroup group;
 private MediaAudioFocus(Context c){audio=(AudioManager)c.getSystemService(Context.AUDIO_SERVICE);group=new MediaFocusGroup(new MediaFocusGroup.Backend(){
  public boolean request(){final long ticket=++generation;AudioFocusRequest next=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()).setOnAudioFocusChangeListener(value->{if(value!=AudioManager.AUDIOFOCUS_GAIN&&ticket==generation)group.lost();},new Handler(Looper.getMainLooper())).build();if(audio.requestAudioFocus(next)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){generation++;audio.abandonAudioFocusRequest(next);return false;}request=next;return true;}
  public void abandon(){generation++;if(request!=null){audio.abandonAudioFocusRequest(request);request=null;}}
 });}
 boolean acquire(Object owner,Runnable lost){return group.acquire(owner,lost);}
 void release(Object owner){group.release(owner);}
}
