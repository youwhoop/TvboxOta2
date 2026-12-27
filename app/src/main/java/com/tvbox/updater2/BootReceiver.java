package com.tvbox.updater2;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String action = intent.getAction();
        if (action == null) return;
        String reason;
        if (Config.ACTION_SET_CONFIG.equals(action)) {
            Config.saveConfig(ctx, intent.getStringExtra("cf_base"),
                    intent.getStringExtra("token"), intent.getStringExtra("github_manifest"));
            UpLog.init(ctx);
            UpLog.i("配置已更新");
            return;
        } else if (Config.ACTION_CHECK_NOW.equals(action)) {
            reason = "manual";
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            reason = "self_replaced";
        } else {
            reason = action;
        }
        UpLog.init(ctx);
        UpLog.i("收到广播 " + action + "，准备启动更新检查");
        Intent service = new Intent(ctx, UpdateService.class);
        service.putExtra("reason", reason);
        try {
            ctx.startForegroundService(service);
        } catch (Exception e) {
            try { ctx.startService(service); } catch (Exception ignored) {}
        }
    }
}
