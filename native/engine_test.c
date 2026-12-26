/* Fault injection: substitutes stream setup and I/O; never opens real audio devices. */
#include <aaudio/AAudio.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
struct AAudioStreamStruct {int direction;};struct AAudioStreamBuilderStruct {int direction;};
static int step,fail_at,live,builders,starts,bad_format,bad_session,start_fail,last_start;
static int reads, read_result, wrong_read, last_close;
static int last_read_frames, stale_prefix;
static int clock_reads, clock_fail;
static int64_t frames_read, frames_written, frames_read_advance, input_written_offset;
static aaudio_result_t mock_create(AAudioStreamBuilder **b){if(++step==fail_at)return AAUDIO_ERROR_INTERNAL;*b=calloc(1,sizeof(**b));builders++;return AAUDIO_OK;}
static aaudio_result_t mock_delete(AAudioStreamBuilder *b){free(b);builders--;return AAUDIO_OK;}
static void mock_direction(AAudioStreamBuilder *b,aaudio_direction_t d){b->direction=d;}
static void mock_int(AAudioStreamBuilder *b,int32_t v){(void)b;(void)v;}
static void mock_data(AAudioStreamBuilder *b,AAudioStream_dataCallback cb,void *u){(void)b;(void)cb;(void)u;}
static void mock_error(AAudioStreamBuilder *b,AAudioStream_errorCallback cb,void *u){(void)b;(void)cb;(void)u;}
static aaudio_result_t mock_open(AAudioStreamBuilder *b,AAudioStream **s){if(++step==fail_at)return AAUDIO_ERROR_INTERNAL;*s=calloc(1,sizeof(**s));(*s)->direction=b->direction;live++;return AAUDIO_OK;}
static aaudio_result_t mock_close(AAudioStream *s){last_close=s->direction;free(s);live--;return AAUDIO_OK;}
static aaudio_result_t mock_stop(AAudioStream *s){(void)s;return AAUDIO_OK;}
static aaudio_result_t mock_start(AAudioStream *s){last_start=s->direction;starts++;return starts==start_fail?AAUDIO_ERROR_INTERNAL:AAUDIO_OK;}
static int32_t mock_rate(AAudioStream *s){(void)s;return 48000;}
static int32_t mock_channels(AAudioStream *s){return s->direction==AAUDIO_DIRECTION_INPUT?1:2;}
static int32_t mock_burst(AAudioStream *s){return s->direction==AAUDIO_DIRECTION_INPUT?240:192;}
static aaudio_performance_mode_t mock_performance(AAudioStream *s){
 return s->direction==AAUDIO_DIRECTION_INPUT?AAUDIO_PERFORMANCE_MODE_NONE:AAUDIO_PERFORMANCE_MODE_LOW_LATENCY;
}
static aaudio_format_t mock_format(AAudioStream *s){return bad_format&&s->direction==AAUDIO_DIRECTION_INPUT?AAUDIO_FORMAT_PCM_FLOAT:AAUDIO_FORMAT_PCM_I16;}
static aaudio_sharing_mode_t mock_sharing(AAudioStream *s){(void)s;return AAUDIO_SHARING_MODE_SHARED;}
static aaudio_session_id_t mock_session(AAudioStream *s){return bad_session||s->direction==AAUDIO_DIRECTION_OUTPUT?AAUDIO_SESSION_ID_NONE:42;}
static aaudio_result_t mock_buffer(AAudioStream *s,int32_t frames){(void)s;if(++step==fail_at)return AAUDIO_ERROR_INTERNAL;return frames;}
static int32_t mock_capacity(AAudioStream *s) { (void)s; return 1920; }
static int64_t mock_frames_read(AAudioStream *s) {
 (void)s;
 int64_t value = frames_read;
 frames_read += frames_read_advance;
 return value;
}
static int64_t mock_frames_written(AAudioStream *s) {
 return frames_written + (s->direction == AAUDIO_DIRECTION_INPUT ? input_written_offset : 0);
}
static aaudio_result_t mock_read(AAudioStream *input, void *data, int32_t frames, int64_t timeout) {
 reads++;
 last_read_frames = frames;
 if (input->direction != AAUDIO_DIRECTION_INPUT || timeout != 0 || read_result > frames) wrong_read++;
 int16_t *pcm = data;
 for (int i = 0; i < read_result && i < frames; i++) pcm[i] = i < stale_prefix ? 30000 : (i % 2 ? -1000 : 1000);
 return read_result;
}
static int mock_clock(clockid_t clock, struct timespec *time) {
 clock_reads++;
 if (clock_fail || clock != CLOCK_MONOTONIC) return -1;
 time->tv_sec = 3;
 time->tv_nsec = clock_reads * 5000;
 return 0;
}
#define clock_gettime mock_clock
#define AAudioStream_getBufferCapacityInFrames mock_capacity
#define AAudioStream_getFramesRead mock_frames_read
#define AAudioStream_getFramesWritten mock_frames_written
#define AAudioStream_read mock_read
#define AAudio_createStreamBuilder mock_create
#define AAudioStreamBuilder_delete mock_delete
#define AAudioStreamBuilder_setDirection mock_direction
#define AAudioStreamBuilder_setFormat mock_int
#define AAudioStreamBuilder_setChannelCount mock_int
#define AAudioStreamBuilder_setSharingMode mock_int
#define AAudioStreamBuilder_setPerformanceMode mock_int
#define AAudioStreamBuilder_setUsage mock_int
#define AAudioStreamBuilder_setContentType mock_int
#define AAudioStreamBuilder_setSessionId mock_int
#define AAudioStreamBuilder_setSampleRate mock_int
#define AAudioStreamBuilder_setDeviceId mock_int
#define AAudioStreamBuilder_setInputPreset mock_int
#define AAudioStreamBuilder_setDataCallback mock_data
#define AAudioStreamBuilder_setErrorCallback mock_error
#define AAudioStreamBuilder_openStream mock_open
#define AAudioStream_close mock_close
#define AAudioStream_requestStop mock_stop
#define AAudioStream_requestStart mock_start
#define AAudioStream_getSampleRate mock_rate
#define AAudioStream_getChannelCount mock_channels
#define AAudioStream_getFramesPerBurst mock_burst
#define AAudioStream_getPerformanceMode mock_performance
#define AAudioStream_getFormat mock_format
#define AAudioStream_getSharingMode mock_sharing
#define AAudioStream_getSessionId mock_session
#define AAudioStream_setBufferSizeInFrames mock_buffer
#include "starbox_audio.c"
static int checks;
#define CHECK(x) do{checks++;if(!(x)){printf("ENGINE_FAIL %d\n",checks);return 1;}}while(0)
int main(void){
 for(fail_at=1;fail_at<=5;fail_at++){step=starts=0;Engine *e=open_engine(1);CHECK(!e);CHECK(live==0&&builders==0);CHECK(starts==0);}
 fail_at=0;step=0;bad_format=1;CHECK(open_engine(1)==NULL);CHECK(live==0&&builders==0);bad_format=0;bad_session=1;CHECK(open_engine(1)==NULL);CHECK(live==0&&builders==0);bad_session=0;
 Engine *e=open_engine(1);CHECK(e!=NULL);CHECK(live==2&&builders==0);CHECK(starts==0);CHECK(atomic_load(&e->gain)==100);CHECK(e->channels==2&&e->rate==48000);
 jlong snapshot[SNAPSHOT_SIZE] = {0};
 CHECK(stream_pending_frames(e->input) == -1);
 frames_read = 2000; frames_written = 2240;
 CHECK(stream_pending_frames(e->input) == 240);
 frames_written = 2000;
 CHECK(stream_pending_frames(e->output) == 0);
 frames_written = 1950;
 CHECK(stream_pending_frames(e->input) == -1);
 frames_written = 5000;
 CHECK(stream_pending_frames(e->output) == -1);
 frames_written = 2240; frames_read_advance = 192;
 CHECK(stream_pending_frames(e->output) == -1);
 frames_read_advance = 0;
 frames_read = 2000;
 input_written_offset = -300;
 snapshot_queues(e, snapshot);
 CHECK(snapshot[INPUT_PENDING_INDEX] == -1 && snapshot[OUTPUT_PENDING_INDEX] == 240);
 frames_written = 1900; input_written_offset = 340;
 snapshot_queues(e, snapshot);
 CHECK(snapshot[INPUT_PENDING_INDEX] == 240 && snapshot[OUTPUT_PENDING_INDEX] == -1);
 input_written_offset = 0;
 snapshot_input_cadence(e->input, snapshot);
 CHECK(snapshot[INPUT_PERFORMANCE_INDEX]==AAUDIO_PERFORMANCE_MODE_NONE);
 CHECK(snapshot[INPUT_BURST_INDEX]==240&&AAudioStream_getFramesPerBurst(e->output)==192);
 int16_t out[8]={1,1,1,1,1,1,1,1};
 CHECK(JNI_METHOD(nativeStartOutput)(NULL,NULL,(jlong)(intptr_t)e)==AAUDIO_OK);
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(out[0]==0&&out[7]==0&&reads==0&&atomic_load(&e->starves)==0);
 CHECK(JNI_METHOD(nativeStartInputIfReady)(NULL,NULL,(jlong)(intptr_t)e)==AAUDIO_OK);
 read_result=4;
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(reads==1&&wrong_read==0&&atomic_load(&e->rendered)==4);
 CHECK(atomic_load(&e->pairIn)==3&&atomic_load(&e->pairOut)==7);

 // Delayed input leaves the missing part of output silent. A later callback can recover.
 atomic_store(&e->rendered,72000);
 read_result=2;
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(out[0]==100&&out[1]==100&&out[2]==-100&&out[3]==-100&&out[4]==0&&out[7]==0);
 read_result=0;
 for(int i=0;i<3;i++)CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(!atomic_load(&e->error)&&atomic_load(&e->starves)==4&&out[0]==0&&out[7]==0);
 read_result=4;
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE&&out[0]==100);
 read_result=AAUDIO_ERROR_DISCONNECTED;
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_STOP);
 CHECK(atomic_load(&e->error)==AAUDIO_ERROR_DISCONNECTED&&out[0]==0&&out[7]==0);
 destroy(e);
 CHECK(live==0&&builders==0&&last_close==AAUDIO_DIRECTION_INPUT);

 e=open_engine(1);starts=0;
 jlong sampledHandle=(jlong)(intptr_t)e;
 CHECK(JNI_METHOD(nativeStartOutput)(NULL,NULL,sampledHandle)==AAUDIO_OK);
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(JNI_METHOD(nativeStartInputIfReady)(NULL,NULL,sampledHandle)==AAUDIO_OK);
 read_result=4;
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(clock_reads==0);
 atomic_store(&e->timingRequested,1);
 read_result=2;
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(clock_reads==0&&atomic_load(&e->timingRequested));
 read_result=4;
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(clock_reads==2&&!atomic_load(&e->timingRequested));
 snapshot_timed_pair(e,snapshot);
 CHECK(snapshot[TIMING_INPUT_FRAME_INDEX]==9&&snapshot[TIMING_OUTPUT_FRAME_INDEX]==15);
 CHECK(snapshot[TIMING_READ_INDEX]==3000005000LL&&snapshot[TIMING_WRITTEN_INDEX]==3000010000LL);
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 snapshot_timed_pair(e,snapshot);
 CHECK(clock_reads==2&&snapshot[TIMING_OUTPUT_FRAME_INDEX]==15);
 clock_fail=1;
 atomic_store(&e->timingRequested,1);
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 clock_fail=0;
 snapshot_timed_pair(e,snapshot);
 CHECK(clock_reads==3&&snapshot[TIMING_WRITTEN_INDEX]==3000010000LL);
 atomic_store(&e->timingRequested,1);
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 snapshot_timed_pair(e,snapshot);
 CHECK(clock_reads==5&&snapshot[TIMING_OUTPUT_FRAME_INDEX]==27);
 destroy(e);CHECK(live==0);

 // A delayed first callback may find 30 ms of input when output needs 20 ms.
 // Keep the freshest 20 ms once and preserve the original input clock indices.
 e=open_engine(1);starts=0;
 jlong trimHandle=(jlong)(intptr_t)e;
 int16_t startupOut[1920];
 CHECK(JNI_METHOD(nativeStartOutput)(NULL,NULL,trimHandle)==AAUDIO_OK);
 CHECK(output_callback(NULL,e,startupOut,960)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(JNI_METHOD(nativeStartInputIfReady)(NULL,NULL,trimHandle)==AAUDIO_OK);
 atomic_store(&e->timingRequested,1);
 stale_prefix=480;
 read_result=1440;
 CHECK(output_callback(NULL,e,startupOut,960)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(last_read_frames==1440&&atomic_load(&e->startupDiscarded)==480&&atomic_load(&e->peak)==1000);
 CHECK(wrong_read==0&&atomic_load(&e->rendered)==960);
 CHECK(atomic_load(&e->pairIn)==1439&&atomic_load(&e->pairOut)==1919);
 snapshot_timed_pair(e,snapshot);
 CHECK(snapshot[TIMING_INPUT_FRAME_INDEX]==1439&&snapshot[TIMING_OUTPUT_FRAME_INDEX]==1919);
 stale_prefix=0;read_result=960;
 CHECK(output_callback(NULL,e,startupOut,960)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(last_read_frames==960&&atomic_load(&e->startupDiscarded)==480&&atomic_load(&e->rendered)==1920);
 CHECK(atomic_load(&e->pairIn)==2399&&atomic_load(&e->pairOut)==2879);
 destroy(e);CHECK(live==0);

 e=open_engine(1);starts=0;start_fail=1;
 jlong handle=(jlong)(intptr_t)e;
 CHECK(JNI_METHOD(nativeStartOutput)(NULL,NULL,handle)==AAUDIO_ERROR_INTERNAL);
 CHECK(starts==1&&last_start==AAUDIO_DIRECTION_OUTPUT&&atomic_load(&e->stop));
 CHECK(JNI_METHOD(nativeStartInputIfReady)(NULL,NULL,handle)<0&&starts==1);
 destroy(e);CHECK(live==0);

 e=open_engine(1);starts=0;start_fail=2;handle=(jlong)(intptr_t)e;
 CHECK(JNI_METHOD(nativeStartOutput)(NULL,NULL,handle)==AAUDIO_OK);
 CHECK(JNI_METHOD(nativeStartInputIfReady)(NULL,NULL,handle)==1&&starts==1);
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(JNI_METHOD(nativeStartInputIfReady)(NULL,NULL,handle)==AAUDIO_ERROR_INTERNAL);
 CHECK(starts==2&&last_start==AAUDIO_DIRECTION_INPUT&&atomic_load(&e->stop));
 destroy(e);CHECK(live==0);

 e=open_engine(1);starts=0;start_fail=0;handle=(jlong)(intptr_t)e;
 CHECK(JNI_METHOD(nativeStartOutput)(NULL,NULL,handle)==AAUDIO_OK);
 for(int i=0;i<10;i++)CHECK(JNI_METHOD(nativeStartInputIfReady)(NULL,NULL,handle)==1&&starts==1);
 CHECK(atomic_load(&e->rendered)==0&&atomic_load(&e->starves)==0);
 for(int i=0;i<8;i++)CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_CONTINUE);
 CHECK(out[0]==0&&out[7]==0&&atomic_load(&e->starves)==0);
 CHECK(JNI_METHOD(nativeStartInputIfReady)(NULL,NULL,handle)==AAUDIO_OK);
 CHECK(starts==2&&last_start==AAUDIO_DIRECTION_INPUT);
 destroy(e);CHECK(live==0);

 e=open_engine(1);starts=0;handle=(jlong)(intptr_t)e;
 CHECK(JNI_METHOD(nativeStartOutput)(NULL,NULL,handle)==AAUDIO_OK);
 error_callback(NULL,e,AAUDIO_ERROR_DISCONNECTED);
 CHECK(JNI_METHOD(nativeStartInputIfReady)(NULL,NULL,handle)==AAUDIO_ERROR_DISCONNECTED&&starts==1);
 destroy(e);CHECK(live==0);

 e=open_engine(1);starts=0;handle=(jlong)(intptr_t)e;
 CHECK(JNI_METHOD(nativeStartOutput)(NULL,NULL,handle)==AAUDIO_OK);
 stop_engine(e);error_callback(NULL,e,AAUDIO_ERROR_DISCONNECTED);
 CHECK(JNI_METHOD(nativeStartInputIfReady)(NULL,NULL,handle)==AAUDIO_ERROR_INVALID_STATE&&starts==1);
 CHECK(atomic_load(&e->error)==0);
 CHECK(output_callback(NULL,e,out,4)==AAUDIO_CALLBACK_RESULT_STOP&&out[0]==0&&out[7]==0);
 destroy(e);CHECK(live==0);
 printf("STARBOX_AUDIO_ENGINE %d\n",checks);return 0;
}
