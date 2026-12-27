package app.harf.launcher;

oneway interface ILight {
    /** كلما صار ما تحت الشريط فاتحًا أو داكنًا. */
    void light(boolean on);
}
