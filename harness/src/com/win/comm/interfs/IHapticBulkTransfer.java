package com.win.comm.interfs;

public interface IHapticBulkTransfer {
    int getHapticMaxPacketSize();
    boolean sendHapticBulk(byte[] buf, int len);
}
