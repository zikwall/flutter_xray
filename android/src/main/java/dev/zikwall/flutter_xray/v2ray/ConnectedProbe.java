package dev.zikwall.flutter_xray.v2ray;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.ResultReceiver;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import dev.zikwall.flutter_xray.v2ray.core.V2rayCoreManager;
import dev.zikwall.flutter_xray.v2ray.utils.AppConfigs;

/** One reply binder per request, including requests that time out or outlive the UI. */
public final class ConnectedProbe {
    private static final String REPLY = "connectedProbeReply";
    // The core bounds both HTTP attempts together at 12 seconds. Allow for IPC.
    static final int REPLY_SECONDS = 14;
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(
            0, 1, 10, TimeUnit.SECONDS, new SynchronousQueue<>(),
            task -> new Thread(task, "XrayConnectedProbe"));

    private ConnectedProbe() {}

    static Long request(Context context, Intent command, String url) {
        CountDownLatch done = new CountDownLatch(1);
        Long[] delay = {null};
        ResultReceiver reply = new ResultReceiver(null) {
            @Override
            protected void onReceiveResult(int code, Bundle data) {
                if (data != null && data.containsKey("delay")) {
                    delay[0] = data.getLong("delay");
                }
                done.countDown();
            }
        };
        command.putExtra("COMMAND", AppConfigs.V2RAY_SERVICE_COMMANDS.MEASURE_DELAY);
        command.putExtra(AppConfigs.EXTRA_DELAY_URL, url);
        command.putExtra(REPLY, reply);
        try {
            if (context.startService(command) == null) return null;
            return done.await(REPLY_SECONDS, TimeUnit.SECONDS) ? delay[0] : null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Called in the service process. Never queue a check against a future tunnel. */
    @SuppressWarnings("deprecation")
    public static void handle(Intent intent) {
        ResultReceiver reply = intent.getParcelableExtra(REPLY);
        if (reply == null) return;
        String url = intent.getStringExtra(AppConfigs.EXTRA_DELAY_URL);
        if (url == null || url.trim().isEmpty()) {
            reply.send(0, null);
            return;
        }
        try {
            WORKER.execute(() -> {
                Bundle result = null;
                try {
                    V2rayCoreManager core = V2rayCoreManager.getInstance();
                    if (core.isV2rayCoreRunning()) {
                        long delay = core.getConnectedV2rayServerDelay(url);
                        if (core.isV2rayCoreRunning()) {
                            result = new Bundle();
                            result.putLong("delay", delay);
                        }
                    }
                } finally {
                    reply.send(0, result);
                }
            });
        } catch (RejectedExecutionException busy) {
            reply.send(0, null);
        }
    }
}
