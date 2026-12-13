package androidx.annotation;

/** Compile-time-only stand-in for androidx.annotation.RestrictTo. */
public @interface RestrictTo {
    Scope[] value();

    enum Scope {
        LIBRARY,
        LIBRARY_GROUP,
        LIBRARY_GROUP_PREFIX,
        SUBCLASSES,
        TESTS,
        GROUP_ID
    }
}
