package io.github.zsteok.astue;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

public final class ErrorMonitor extends Service {
    static BridgeClient client;
    private ScheduledExecutorService worker;
    private int previousFailure = -1;
    private int missed;
    private String revision = "";

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (client == null) { stopSelf(); return START_NOT_STICKY; }
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("monitor", "Astue 连接", NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel("errors", "Astue 任务报错", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, ErrorMonitor.class).setAction("stop"),
                PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, notice("monitor", "Astue 正在监听桥接", "可在通知中停止。")
                .setOngoing(true).addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stop).build());
        if (worker == null) {
            worker = Executors.newSingleThreadScheduledExecutor();
            worker.scheduleWithFixedDelay(() -> check(manager), 0, 2, TimeUnit.SECONDS);
        }
        return START_NOT_STICKY;
    }

    private Notification.Builder notice(String channel, String title, String text) {
        PendingIntent activity = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, channel).setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(title).setContentText(text).setContentIntent(activity);
    }

    private void check(NotificationManager manager) {
        try {
            JSONObject state = client.request("state", null, revision);
            missed = 0;
            if (state == null) return;
            int failure = state.optInt("failure");
            if (failure > 0 && failure != previousFailure && !state.optString("error").isEmpty()) {
                manager.notify(2, notice("errors", "Astue 任务报错", "打开 Astue 查看错误详情。")
                        .setColor(0xffcc354f).setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build());
            }
            previousFailure = failure;
            revision = state.optString("revision");
        } catch (Exception error) {
            if (++missed == 2) manager.notify(3, notice("errors", "Astue 已断开", "检查电脑、桥接进程或私有网络。")
                    .setColor(0xffcc354f).setAutoCancel(true).build());
        }
    }

    @Override public void onTimeout(int startId, int foregroundServiceType) { stopSelf(startId); }
    @Override public void onDestroy() {
        if (worker != null) worker.shutdownNow();
        super.onDestroy();
    }
}
