package com.classup.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 「测试胶囊」临时通知的「知道了 / 打开 App」动作接收器。
 *
 * <p>只处理测试胶囊通知的显式广播。</p>
 */
public class CapsuleTestReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        if (OverlayService.ACTION_TRANSIENT_DISMISS.equals(action)) {
            OverlayService.cancelTransientCapsule(context);
            return;
        }
        if (OverlayService.ACTION_TRANSIENT_OPEN.equals(action)) {
            OverlayService.cancelTransientCapsule(context);
            OverlayService.openAppFromReceiver(context);
        }
    }
}
