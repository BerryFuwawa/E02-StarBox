#include <stdio.h>
#include "audio_core.h"
int main(void){int result=core_selftest();printf("STARBOX_AUDIO_CORE %d\n",result);return result>0?0:1;}
