package com.android.launcher3.util;

public interface BackPressHandler {
    boolean canHandleBack();
    void onBackInvoked();
    default void onBackStarted() {}
    default void onBackProgressed(float progress) {}
    default void onBackCancelled() {}
}