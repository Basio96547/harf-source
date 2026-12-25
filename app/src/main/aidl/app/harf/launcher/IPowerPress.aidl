package app.harf.launcher;

oneway interface IPowerPress {
    /** [down] لحظة نزول الإصبع، ثم مرة عند رفعه إن كانت ضغطة قصيرة وحدها. */
    void power(boolean down);
}
