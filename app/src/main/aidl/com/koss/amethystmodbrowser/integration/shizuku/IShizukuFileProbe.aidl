package com.koss.amethystmodbrowser.integration.shizuku;

interface IShizukuFileProbe {
    String inspect(String absolutePath);
    String testWrite(String absolutePath);
    void destroy() = 16777114;
}
