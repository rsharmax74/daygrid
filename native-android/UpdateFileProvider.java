package com.daygrid.app;

import androidx.core.content.FileProvider;

/**
 * Dedicated FileProvider subclass so DayGrid's APK update provider
 * does not collide with Capacitor's built-in FileProvider during manifest merging.
 */
public class UpdateFileProvider extends FileProvider {
}
