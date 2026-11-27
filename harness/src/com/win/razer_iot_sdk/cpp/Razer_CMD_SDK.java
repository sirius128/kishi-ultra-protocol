package com.win.razer_iot_sdk.cpp;

import com.win.comm.interfs.ITransfer;
import com.win.razer_iot_sdk.interfs.IOuter;
import com.win.razer_iot_sdk.interfs.IPoster;

public final class Razer_CMD_SDK {
    public static final Razer_CMD_SDK INSTANCE = new Razer_CMD_SDK();
    static { kishi.Libs.load(); }
    private Razer_CMD_SDK() {}

    public native synchronized void cleanTransferAndVirtualCfg(int i, String s);
    public native synchronized void delay(int i);
    public native synchronized String getCppVersion();
    public native synchronized byte[] make(int i, String s, String s2, boolean z, int i2, String s3);
    public native synchronized byte[] makePayload(int i, String s, byte[] b, boolean z, int i2, String s2);
    public native synchronized boolean parse(int i, byte[] b, int[] ia, String[] sa, boolean z, boolean z2, int i2, String s, String s2, boolean z3, String s3);
    public native synchronized int sendCmdJson(int i, String s, String s2, int i2, String s3, int i3);
    public native synchronized int sendCmdPayload(int i, String s, byte[] b, int i2, String s2, int i3);
    public native synchronized void setSdkTransferInfo(ITransfer t, IPoster p, IOuter o, int i, int i2, boolean z, String s);
    public native synchronized int virtual(int i, String s, String s2, int i2, String s3);
    public native synchronized int virtual(int i, String s, byte[] b, int i2, String s2);
}
