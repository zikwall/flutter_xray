package dev.zikwall.flutter_xray.v2ray;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.concurrent.Executor;

import dev.zikwall.flutter_xray.v2ray.utils.AppConfigs;
import io.flutter.plugin.common.MethodCall;
import io.flutter.plugin.common.MethodChannel;

/** Platform-thread bridge for asynchronous VPN package preflight. */
public final class VpnStart {
    private final StartPreflight<ArrayList<String>> preflight;

    public VpnStart(Executor worker) {
        Handler main = new Handler(Looper.getMainLooper());
        preflight = new StartPreflight<>(worker, main::post);
    }

    public boolean cancel() {
        if (!preflight.busy()) return false;
        preflight.cancel();
        return true;
    }

    public void start(Context context, MethodCall call, MethodChannel.Result result) {
        if (preflight.busy() || V2rayController.getConnectionState()
                != AppConfigs.V2RAY_STATES.V2RAY_DISCONNECTED) {
            throw new IllegalStateException("An Xray connection is already starting or running");
        }
        boolean proxy = Boolean.TRUE.equals(call.argument("proxy_only"));
        ArrayList<String> packages = call.argument("blocked_apps");
        StartPreflight.Reply<ArrayList<String>> reply =
                new StartPreflight.Reply<ArrayList<String>>() {
            @Override
            public void ready(ArrayList<String> filtered) {
                try {
                    AppConfigs.NOTIFICATION_DISCONNECT_BUTTON_NAME =
                            call.argument("notificationDisconnectButtonName");
                    V2rayController.startPrepared(context, call.argument("remark"),
                            call.argument("config"), filtered, call.argument("bypass_subnets"),
                            call.argument("tunnel_backend"), proxy
                                    ? AppConfigs.V2RAY_CONNECTION_MODES.PROXY_ONLY
                                    : AppConfigs.V2RAY_CONNECTION_MODES.VPN_TUN);
                } catch (RuntimeException error) {
                    failed(error);
                    return;
                }
                result.success(null);
            }

            @Override
            public void failed(RuntimeException error) {
                result.error("START_FAILED", error.getMessage(), error.getClass().getSimpleName());
            }

            @Override
            public void cancelled() {
                result.error("START_CANCELLED", "VPN start cancelled", null);
            }
        };
        if (proxy || packages == null || packages.isEmpty()) {
            reply.ready(packages);
            return;
        }
        preflight.submit(() -> V2rayController.installedBlockedApplications(context, packages), reply);
    }
}
