package com.rp.controller;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;

public class RemoteAccessibilityService extends AccessibilityService {
    public static RemoteAccessibilityService instance;

    @Override public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {
        // Android may interrupt the accessibility service; commands will be ignored until it reconnects.
    }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    public boolean isReady() { return instance == this; }

    public void tap(float nx, float ny) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float x = Math.max(0, Math.min(dm.widthPixels-1, nx * dm.widthPixels));
        float y = Math.max(0, Math.min(dm.heightPixels-1, ny * dm.heightPixels));
        Path p = new Path(); p.moveTo(x,y);
        GestureDescription.StrokeDescription s = new GestureDescription.StrokeDescription(p,0,60);
        dispatchGesture(new GestureDescription.Builder().addStroke(s).build(),null,null);
    }

    public void swipe(float x1,float y1,float x2,float y2) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        Path p = new Path();
        p.moveTo(x1*dm.widthPixels,y1*dm.heightPixels);
        p.lineTo(x2*dm.widthPixels,y2*dm.heightPixels);
        GestureDescription.StrokeDescription s = new GestureDescription.StrokeDescription(p,0,300);
        dispatchGesture(new GestureDescription.Builder().addStroke(s).build(),null,null);
    }
    public void recents() {
        performGlobalAction(GLOBAL_ACTION_RECENTS);
    }
}
