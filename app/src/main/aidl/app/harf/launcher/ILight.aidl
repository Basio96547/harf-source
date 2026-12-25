package app.harf.launcher;

oneway interface ILight {
    /** من 0 للأسود إلى 1 للأبيض. */
    void light(float level);
}
