package com.win.comm.interfs;

public interface ITransfer {
    boolean read(byte[] buf, int[] len, int timeout);
    boolean write(byte[] buf, int len, int timeout);
}
