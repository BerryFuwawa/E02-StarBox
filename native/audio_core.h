#ifndef STARBOX_AUDIO_CORE_H
#define STARBOX_AUDIO_CORE_H
#include <stdint.h>
#include <stdatomic.h>

static int16_t scale_sample(int16_t s,int gain,uint64_t elapsedFrames,int rate){if(gain<0)gain=0;if(gain>350)gain=350;uint64_t ramp=(uint64_t)rate*3/2;if(elapsedFrames>ramp)elapsedFrames=ramp;int64_t value=(int64_t)s*gain*(int64_t)elapsedFrames/(1000*(int64_t)ramp);return (int16_t)value;}

static int render_pcm(const int16_t *input, int got, int16_t *output, int count,
                      int channels, int gain, uint64_t elapsed, int rate) {
 int peak = 0;
 for (int frame = 0; frame < count; frame++) {
  int16_t sample = frame < got ? input[frame] : 0;
  int level = sample < 0 ? -(int)sample : sample;
  if (level > peak) peak = level;
  int16_t rendered = scale_sample(sample, gain, elapsed + frame, rate);
  for (int channel = 0; channel < channels; channel++) {
   output[frame * channels + channel] = rendered;
  }
 }
 return peak;
}

static int core_selftest(void) {
 int checks = 0;
 int16_t mono[] = {1000, -1000, 32767, -32768};
 int16_t stereo[8];
#define CHECK(x) do { checks++; if (!(x)) return -checks; } while (0)
 CHECK(render_pcm(mono, 2, stereo, 4, 2, 100, 72000, 48000) == 1000);
 CHECK(stereo[0] == 100 && stereo[1] == 100 && stereo[2] == -100 && stereo[3] == -100);
 CHECK(stereo[4] == 0 && stereo[5] == 0 && stereo[6] == 0 && stereo[7] == 0);
 CHECK(render_pcm(mono, 0, stereo, 4, 2, 100, 72000, 48000) == 0);
 CHECK(stereo[0] == 0 && stereo[7] == 0);
 CHECK(render_pcm(mono, 4, stereo, 4, 2, 100, 72000, 48000) == 32768);
 CHECK(stereo[4] == 3276 && stereo[5] == 3276 && stereo[6] == -3276 && stereo[7] == -3276);
 CHECK(scale_sample(32767, 1000, 72000, 48000) == 11468);
 CHECK(scale_sample(-32768, 1000, 72000, 48000) == -11468);
 CHECK(scale_sample(30000, -1, 72000, 48000) == 0);
 CHECK(scale_sample(30000, 100, 0, 48000) == 0);
 CHECK(scale_sample(30000, 100, 36000, 48000) == 1500);
#undef CHECK
 return checks;
}
#endif
