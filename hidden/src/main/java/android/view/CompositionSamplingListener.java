package android.view;

import java.util.concurrent.Executor;

public abstract class CompositionSamplingListener {
    public CompositionSamplingListener(Executor executor) { }

    /** من 0 إلى 1. */
    public abstract void onSampleCollected(float medianLuma);
}
