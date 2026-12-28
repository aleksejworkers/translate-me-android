package app.translateme.call;

oneway interface ICallProbeListener {
    void onStage(int stage);

    /** Loudness only, never audio. frames are 20 ms long; note explains a failure or is empty. */
    void onMeasured(String name, int peak, int voicedFrames, int frames, String note);

    /** error is empty on success. */
    void onFinished(String error);
}
