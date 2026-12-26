#include <aaudio/AAudio.h>
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "audio_core.h"
typedef struct {
 AAudioStream *input, *output;
 int rate, channels, scratchFrames;
 int16_t *scratch;
 _Atomic int stop, inputStarted, error, gain, peak, currentPeak;
 _Atomic uint64_t rendered, submitted, starves, pairSerial, pairIn, pairOut;
 _Atomic uint64_t startupDiscarded;
 _Atomic int timingRequested;
 _Atomic uint64_t timingSerial, timingIn, timingOut;
 _Atomic int64_t timingReadAt, timingWrittenAt;
} Engine;

static _Atomic int last_error;

static void fail(Engine *e, int error) {
 int zero = 0;
 atomic_compare_exchange_strong(&e->error, &zero, error);
}

static int64_t monotonic_nanos(void) {
 struct timespec time;
 if (clock_gettime(CLOCK_MONOTONIC, &time) != 0) return -1;
 return (int64_t)time.tv_sec * 1000000000LL + time.tv_nsec;
}

static aaudio_data_callback_result_t output_callback(AAudioStream *stream, void *user, void *data, int32_t count) {
 (void)stream;
 Engine *e = user;
 if (count <= 0) return AAUDIO_CALLBACK_RESULT_CONTINUE;
 size_t outputBytes = (size_t)count * e->channels * sizeof(int16_t);
 if (atomic_load(&e->stop) || atomic_load(&e->error)) {
  memset(data, 0, outputBytes);
  return AAUDIO_CALLBACK_RESULT_STOP;
 }
 if (count > e->scratchFrames) {
  fail(e, -10001);
  memset(data, 0, outputBytes);
  return AAUDIO_CALLBACK_RESULT_STOP;
 }

 uint64_t submitted = atomic_load(&e->submitted);
 if (!atomic_load(&e->inputStarted)) {
  memset(data, 0, outputBytes);
  atomic_store(&e->submitted, submitted + count);
  return AAUDIO_CALLBACK_RESULT_CONTINUE;
 }

 uint64_t rendered = atomic_load(&e->rendered);
 int32_t requested = count;
 if (rendered == 0) {
  // Before the first audible block, make room for up to 10 ms of older input.
  // The read is nonblocking and the normal one-block read resumes after startup.
  int32_t extra = e->scratchFrames - count;
  int32_t limit = e->rate / 100;
  if (extra > limit) extra = limit;
  if (extra > count) extra = count;
  requested += extra;
 }
 int32_t got = AAudioStream_read(e->input, e->scratch, requested, 0);
 if (atomic_load(&e->stop) || atomic_load(&e->error) || got < 0) {
  if (got < 0 && !atomic_load(&e->stop)) fail(e, got);
  memset(data, 0, outputBytes);
  return AAUDIO_CALLBACK_RESULT_STOP;
 }

 int32_t discard = got > count ? got - count : 0;
 got -= discard;
 if (discard > 0) atomic_store(&e->startupDiscarded, discard);
 uint64_t inputOffset = atomic_load(&e->startupDiscarded);
 // Only the block requested by the monitor reads the clock. A short input
 // block still follows the normal silence-fill and recovery path.
 int64_t readAt = got == count && atomic_load(&e->timingRequested)
     && atomic_exchange(&e->timingRequested, 0) ? monotonic_nanos() : -1;
 int peak = render_pcm(e->scratch + discard, got, data, count, e->channels, atomic_load(&e->gain), rendered, e->rate);
 int64_t writtenAt = readAt > 0 ? monotonic_nanos() : -1;
 if (readAt > 0 && writtenAt >= readAt) {
  atomic_fetch_add(&e->timingSerial, 1);
  atomic_store(&e->timingIn, inputOffset + rendered + got - 1);
  atomic_store(&e->timingOut, submitted + got - 1);
  atomic_store(&e->timingReadAt, readAt);
  atomic_store(&e->timingWrittenAt, writtenAt);
  atomic_fetch_add(&e->timingSerial, 1);
 }
 atomic_store(&e->currentPeak, peak);
 if (peak > atomic_load(&e->peak)) atomic_store(&e->peak, peak);
 atomic_store(&e->submitted, submitted + count);
 if (rendered > 0 && got < count) atomic_fetch_add(&e->starves, 1);
 if (got > 0) {
  atomic_store(&e->rendered, rendered + got);
  atomic_fetch_add(&e->pairSerial, 1);
  atomic_store(&e->pairIn, inputOffset + rendered + got - 1);
  atomic_store(&e->pairOut, submitted + got - 1);
  atomic_fetch_add(&e->pairSerial, 1);
 }
 return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

static void error_callback(AAudioStream *stream,void *user,aaudio_result_t error){(void)stream;Engine *e=user;if(!atomic_load(&e->stop))fail(e,error);}
static void stop_engine(Engine *e){if(!e)return;atomic_store(&e->stop,1);if(e->output)AAudioStream_requestStop(e->output);if(e->input)AAudioStream_requestStop(e->input);}
static void destroy(Engine *e){if(!e)return;stop_engine(e);if(e->output)AAudioStream_close(e->output);if(e->input)AAudioStream_close(e->input);free(e->scratch);free(e);}
static Engine *open_engine(int device){Engine *e=calloc(1,sizeof(*e));if(!e){atomic_store(&last_error,-10004);return NULL;}AAudioStreamBuilder *b=NULL;aaudio_result_t result=AAudio_createStreamBuilder(&b);if(result!=AAUDIO_OK)goto error;
 AAudioStreamBuilder_setDirection(b,AAUDIO_DIRECTION_OUTPUT);AAudioStreamBuilder_setFormat(b,AAUDIO_FORMAT_PCM_I16);AAudioStreamBuilder_setChannelCount(b,2);AAudioStreamBuilder_setSharingMode(b,AAUDIO_SHARING_MODE_SHARED);AAudioStreamBuilder_setPerformanceMode(b,AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);AAudioStreamBuilder_setUsage(b,AAUDIO_USAGE_MEDIA);AAudioStreamBuilder_setContentType(b,AAUDIO_CONTENT_TYPE_SPEECH);AAudioStreamBuilder_setDataCallback(b,output_callback,e);AAudioStreamBuilder_setErrorCallback(b,error_callback,e);
 result=AAudioStreamBuilder_openStream(b,&e->output);AAudioStreamBuilder_delete(b);b=NULL;if(result!=AAUDIO_OK)goto error;e->rate=AAudioStream_getSampleRate(e->output);e->channels=AAudioStream_getChannelCount(e->output);int burst=AAudioStream_getFramesPerBurst(e->output);if(e->rate<8000||e->rate>96000||e->channels!=2||burst<=0||burst>e->rate/5||AAudioStream_getFormat(e->output)!=AAUDIO_FORMAT_PCM_I16||AAudioStream_getSharingMode(e->output)!=AAUDIO_SHARING_MODE_SHARED){result=-10005;goto error;}
 result=AAudioStream_setBufferSizeInFrames(e->output,burst*2);if(result<0)goto error;
 result=AAudio_createStreamBuilder(&b);if(result!=AAUDIO_OK)goto error;AAudioStreamBuilder_setDirection(b,AAUDIO_DIRECTION_INPUT);AAudioStreamBuilder_setFormat(b,AAUDIO_FORMAT_PCM_I16);AAudioStreamBuilder_setChannelCount(b,1);AAudioStreamBuilder_setSampleRate(b,e->rate);AAudioStreamBuilder_setDeviceId(b,device);AAudioStreamBuilder_setInputPreset(b,AAUDIO_INPUT_PRESET_GENERIC);AAudioStreamBuilder_setSharingMode(b,AAUDIO_SHARING_MODE_SHARED);AAudioStreamBuilder_setPerformanceMode(b,AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);AAudioStreamBuilder_setSessionId(b,AAUDIO_SESSION_ID_ALLOCATE);AAudioStreamBuilder_setErrorCallback(b,error_callback,e);
 result=AAudioStreamBuilder_openStream(b,&e->input);AAudioStreamBuilder_delete(b);b=NULL;if(result!=AAUDIO_OK)goto error;
 if(AAudioStream_getSampleRate(e->input)!=e->rate||AAudioStream_getChannelCount(e->input)!=1||AAudioStream_getFormat(e->input)!=AAUDIO_FORMAT_PCM_I16||AAudioStream_getSharingMode(e->input)!=AAUDIO_SHARING_MODE_SHARED||AAudioStream_getSessionId(e->input)<=0){result=-10006;goto error;}
 e->scratchFrames = AAudioStream_getBufferCapacityInFrames(e->output);
 if (e->scratchFrames < burst) { result = -10007; goto error; }
 e->scratch = calloc((size_t)e->scratchFrames, sizeof(*e->scratch));
 if (!e->scratch) { result = -10004; goto error; }
 atomic_store(&e->gain, 100);
 return e;
 error:if(b)AAudioStreamBuilder_delete(b);atomic_store(&last_error,result);destroy(e);return NULL;}
#define JNI_METHOD(name) Java_com_e02_starbox_preview_NativeAudio_##name
JNIEXPORT jlong JNICALL JNI_METHOD(nativeOpen)(JNIEnv *env,jclass cls,jint device){(void)env;(void)cls;return (jlong)(intptr_t)open_engine(device);}
JNIEXPORT jint JNICALL JNI_METHOD(nativeLastError)(JNIEnv *env,jclass cls){(void)env;(void)cls;return atomic_load(&last_error);}
static aaudio_result_t start_stream(Engine *engine, AAudioStream *stream) {
 if (atomic_load(&engine->stop)) return AAUDIO_ERROR_INVALID_STATE;
 int error = atomic_load(&engine->error);
 if (error != AAUDIO_OK) return error;
 aaudio_result_t result = AAudioStream_requestStart(stream);
 if (result != AAUDIO_OK) {
  fail(engine, result);
  stop_engine(engine);
 }
 return result;
}

JNIEXPORT jint JNICALL JNI_METHOD(nativeStartOutput)(JNIEnv *env, jclass cls, jlong handle) {
 (void)env; (void)cls;
 Engine *engine = (Engine *)(intptr_t)handle;
 return engine ? start_stream(engine, engine->output) : AAUDIO_ERROR_INVALID_STATE;
}

JNIEXPORT jint JNICALL JNI_METHOD(nativeStartInputIfReady)(JNIEnv *env, jclass cls, jlong handle) {
 (void)env; (void)cls;
 Engine *engine = (Engine *)(intptr_t)handle;
 if (!engine || atomic_load(&engine->stop)) return AAUDIO_ERROR_INVALID_STATE;
 int error = atomic_load(&engine->error);
 if (error != AAUDIO_OK) return error;
 // The first output callback supplies silence and advances submitted.
 if (atomic_load(&engine->submitted) == 0) return 1;
 if (atomic_load(&engine->inputStarted)) return AAUDIO_OK;
 aaudio_result_t result = start_stream(engine, engine->input);
 if (result == AAUDIO_OK) atomic_store(&engine->inputStarted, 1);
 return result;
}
JNIEXPORT void JNICALL JNI_METHOD(nativeStop)(JNIEnv *env,jclass cls,jlong handle){(void)env;(void)cls;stop_engine((Engine*)(intptr_t)handle);}
JNIEXPORT void JNICALL JNI_METHOD(nativeClose)(JNIEnv *env,jclass cls,jlong handle){(void)env;(void)cls;destroy((Engine*)(intptr_t)handle);}
JNIEXPORT void JNICALL JNI_METHOD(nativeGain)(JNIEnv *env,jclass cls,jlong handle,jint gain){(void)env;(void)cls;Engine *e=(Engine*)(intptr_t)handle;if(e)atomic_store(&e->gain,gain<0?0:gain>350?350:gain);}
enum {
 INPUT_PERFORMANCE_INDEX = 32, INPUT_BURST_INDEX,
 INPUT_PENDING_INDEX, OUTPUT_PENDING_INDEX,
 TIMING_INPUT_FRAME_INDEX, TIMING_OUTPUT_FRAME_INDEX,
 TIMING_READ_INDEX, TIMING_WRITTEN_INDEX,
 STARTUP_DISCARDED_INDEX, SNAPSHOT_SIZE
};

static void snapshot_input_cadence(AAudioStream *input, jlong *snapshot) {
 snapshot[INPUT_PERFORMANCE_INDEX] = AAudioStream_getPerformanceMode(input);
 snapshot[INPUT_BURST_INDEX] = AAudioStream_getFramesPerBurst(input);
}

static int64_t stream_pending_frames(AAudioStream *stream) {
 int32_t capacity = AAudioStream_getBufferCapacityInFrames(stream);
 int64_t read = AAudioStream_getFramesRead(stream);
 int64_t written = AAudioStream_getFramesWritten(stream);
 // Do not combine counters on opposite sides of an intervening read.
 if (capacity <= 0 || read < 0 || written <= 0 || written < read ||
     written - read > capacity || read != AAudioStream_getFramesRead(stream)) return -1;
 return written - read;
}

static void snapshot_queues(Engine *e, jlong *snapshot) {
 snapshot[INPUT_PENDING_INDEX] = stream_pending_frames(e->input);
 snapshot[OUTPUT_PENDING_INDEX] = stream_pending_frames(e->output);
}

static void snapshot_timed_pair(Engine *e, jlong *snapshot) {
 for (int i = 0; i < 3; i++) {
  uint64_t serial = atomic_load(&e->timingSerial);
  if (serial == 0 || (serial & 1)) continue;
  uint64_t input = atomic_load(&e->timingIn), output = atomic_load(&e->timingOut);
  int64_t readAt = atomic_load(&e->timingReadAt), writtenAt = atomic_load(&e->timingWrittenAt);
  if (serial != atomic_load(&e->timingSerial)) continue;
  snapshot[TIMING_INPUT_FRAME_INDEX] = input;
  snapshot[TIMING_OUTPUT_FRAME_INDEX] = output;
  snapshot[TIMING_READ_INDEX] = readAt;
  snapshot[TIMING_WRITTEN_INDEX] = writtenAt;
  return;
 }
}

JNIEXPORT jlongArray JNICALL JNI_METHOD(nativeSnapshot)(JNIEnv *env,jclass cls,jlong handle,jboolean timestamp){(void)cls;Engine *e=(Engine*)(intptr_t)handle;if(!e)return NULL;jlong v[SNAPSHOT_SIZE]={0};
 v[0]=e->rate;v[1]=AAudioStream_getSampleRate(e->input);v[2]=AAudioStream_getChannelCount(e->input);v[3]=e->channels;v[4]=AAudioStream_getSessionId(e->input);v[5]=AAudioStream_getSessionId(e->output);v[6]=AAudioStream_getBufferSizeInFrames(e->input);v[7]=AAudioStream_getFramesPerBurst(e->output);v[8]=AAudioStream_getBufferSizeInFrames(e->output);v[9]=AAudioStream_getBufferCapacityInFrames(e->output);v[10]=AAudioStream_getPerformanceMode(e->output);v[11]=AAudioStream_getSharingMode(e->output);v[12]=v[13]=atomic_load(&e->rendered);v[14]=atomic_load(&e->submitted);v[15]=atomic_load(&e->peak);v[16]=atomic_load(&e->starves);v[18]=AAudioStream_getXRunCount(e->output);v[19]=AAudioStream_getXRunCount(e->input);v[20]=atomic_load(&e->error);v[21]=v[23]=-1;
 if(timestamp){int64_t frame,time;if(AAudioStream_getTimestamp(e->input,CLOCK_MONOTONIC,&frame,&time)==AAUDIO_OK){v[21]=frame;v[22]=time;}if(AAudioStream_getTimestamp(e->output,CLOCK_MONOTONIC,&frame,&time)==AAUDIO_OK){v[23]=frame;v[24]=time;}}
 v[26]=AAudioStream_getState(e->output);v[27]=atomic_load(&e->currentPeak);v[28]=AAudioStream_getDeviceId(e->input);v[29]=AAudioStream_getDeviceId(e->output);v[30]=v[31]=-1;
 for(int i=0;i<3;i++){uint64_t version=atomic_load(&e->pairSerial);if(version&1)continue;uint64_t in=atomic_load(&e->pairIn),out=atomic_load(&e->pairOut);if(version==atomic_load(&e->pairSerial)&&version>0){v[30]=out;v[31]=in;break;}}
 snapshot_input_cadence(e->input, v);
 v[STARTUP_DISCARDED_INDEX] = atomic_load(&e->startupDiscarded);
 v[INPUT_PENDING_INDEX] = v[OUTPUT_PENDING_INDEX] = -1;
 v[TIMING_INPUT_FRAME_INDEX] = v[TIMING_OUTPUT_FRAME_INDEX] = -1;
 v[TIMING_READ_INDEX] = v[TIMING_WRITTEN_INDEX] = -1;
 if (timestamp && v[12] > 0 && v[20] == 0 && !atomic_load(&e->stop))
  snapshot_queues(e, v);
 if (timestamp)
  snapshot_timed_pair(e, v);
 if (atomic_load(&e->inputStarted) && !atomic_load(&e->stop) && !atomic_load(&e->error))
  atomic_store(&e->timingRequested, 1);
 jlongArray out=(*env)->NewLongArray(env,SNAPSHOT_SIZE);if(out)(*env)->SetLongArrayRegion(env,out,0,SNAPSHOT_SIZE,v);return out;}
JNIEXPORT jint JNICALL JNI_METHOD(nativeSelfTest)(JNIEnv *env,jclass cls){(void)env;(void)cls;return core_selftest();}
