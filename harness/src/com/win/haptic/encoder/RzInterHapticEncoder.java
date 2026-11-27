package com.win.haptic.encoder;

public final class RzInterHapticEncoder {
    static { kishi.Libs.load(); }
    public native int encodeHapticsOnDeviceJNI(int id, short[] buf, long len, int ch, double sr, double gain);
    public native int getHapticPayloadJNI(int id, byte[] out, long len);
    public native long getHapticPayloadSizeJNI(int id);
    public native int setupEncoderJNI(String report, int[] outId);
    public native int terminateAllEncodersJNI();
    public native int terminateEncoderJNI(int id);
    public native int updateEncoderParametersFromJSONOnDeviceJNI(int id, String json);
}
