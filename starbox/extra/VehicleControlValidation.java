package com.e02.starbox.preview;
/** Never enable from a preference or untrusted caller. Require scoped OEM control verification. */
public final class VehicleControlValidation {
 public static final boolean MEDIA_WRITE_VERIFIED=true; // P145: approved 10 -> 9 -> 10, read back and restored, 2026-10-24.
 public static final boolean BRIGHTNESS_WRITE_VERIFIED=true; // P145: 10 -> 20 -> 10, readback + OEM slider screenshots; automatic mode restored. No luminance measurement.
 public static boolean writable(String field){return "media".equals(field)?MEDIA_WRITE_VERIFIED:"brightness".equals(field)&&BRIGHTNESS_WRITE_VERIFIED;}
}
