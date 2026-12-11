package com.cjd.spaceextract;

import com.cjd.spaceextract.PrivPipeEnds;

// The whole Shizuku surface of Pack by CJVFX: connect() opens one
// PrivProtocol conversation over pipes (see PrivShizukuService).
// Everything else — listing, reading, writing game folders —
// travels over that conversation, so this interface never changes
// when the protocol grows a command.
interface IPrivPipe {
    PrivPipeEnds connect() = 1;

    // Shizuku calls this (transaction 16777114 by convention) when
    // the service should shut down.
    void destroy() = 16777114;
}
