package com.win.razer_iot_sdk.interfs;

public abstract class IPoster {
    private int mProduceType;
    private String mUniqueDeviceID = "";
    public int onPost(String a, String b, String c, String d, int i, int j, int k) { return -1; }
    public int onPost(String a, byte[] b, String c, String d, int i, int j, int k) { return -1; }
    public final int getMProduceType() { return mProduceType; }
    public final void setMProduceType(int i) { mProduceType = i; }
    public final String getMUniqueDeviceID() { return mUniqueDeviceID; }
    public final void setMUniqueDeviceID(String s) { mUniqueDeviceID = s; }
}
