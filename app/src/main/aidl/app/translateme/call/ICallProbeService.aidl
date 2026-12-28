package app.translateme.call;

import app.translateme.call.ICallProbeListener;

/** Runs as the ADB shell user. Deliberately narrow: it cannot run commands or return audio. */
interface ICallProbeService {
    /** Called by Shizuku; the code is fixed by Shizuku. */
    void destroy() = 16777114;

    /** speech is 16 kHz mono PCM16LE, may be empty. */
    void start(in byte[] speech, ICallProbeListener listener) = 1;

    void stop() = 2;
}
