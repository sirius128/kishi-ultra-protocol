package com.win.razer_iot_sdk.interfs;

public abstract class IOuter {
    private int mProduceType;
    private String mUniqueDeviceID = "";
    public int onResult(String s) { return 0; }
    public final int getMProduceType() { return mProduceType; }
    public final void setMProduceType(int i) { mProduceType = i; }
    public final String getMUniqueDeviceID() { return mUniqueDeviceID; }
    public final void setMUniqueDeviceID(String s) { mUniqueDeviceID = s; }
}
