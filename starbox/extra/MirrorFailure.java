// SPDX-License-Identifier: GPL-3.0-only
package com.e02.starbox.preview;

/** Fixed, non-sensitive failure stages. Never log media payloads or pairing details. */
enum MirrorFailure {
 UNSUPPORTED_CODEC("镜像画面格式暂不支持"),
 INVALID_FRAME("镜像画面数据无效"),
 FRAME_TOO_LARGE("镜像画面数据过大"),
 BACKPRESSURE("镜像画面接收等待超时"),
 DECODER_INITIALIZATION("镜像画面解码初始化失败"),
 DECODER_INPUT_TOO_SMALL("镜像画面解码输入缓冲不足"),
 DECODER_INPUT_TIMEOUT("镜像画面解码输入等待超时"),
 DECODER_RUNTIME("镜像画面解码处理失败"),
 UNSUPPORTED_SIZE("镜像画面尺寸超出支持范围"),
 VIEWER_OPEN("镜像画面打开失败");
 final String message;
 MirrorFailure(String message){this.message=message;}
}
