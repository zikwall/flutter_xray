package dev.zikwall.flutter_xray.v2ray;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import dev.zikwall.flutter_xray.tunnel.TunnelBackendKind;
import dev.zikwall.flutter_xray.v2ray.core.V2rayCoreManager;
import dev.zikwall.flutter_xray.v2ray.services.V2rayProxyOnlyService;
import dev.zikwall.flutter_xray.v2ray.services.V2rayVPNService;
import dev.zikwall.flutter_xray.v2ray.services.VpnNetworkBuilder;
import dev.zikwall.flutter_xray.v2ray.utils.AppConfigs;
import dev.zikwall.flutter_xray.v2ray.utils.Utilities;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import libv2ray.Libv2ray;

public class V2rayController {
    private static final ConnectionLifecycleGuard CONNECTION_LIFECYCLE =
            new ConnectionLifecycleGuard();

    public static void init(final Context context, final int app_icon, final String app_name) {
        Utilities.copyAssets(context);
        AppConfigs.APPLICATION_ICON = app_icon;
        AppConfigs.APPLICATION_NAME = app_name;
    }

    public static void StartV2ray(final Context context, final String remark, final String config,
            final ArrayList<String> blocked_apps, final ArrayList<String> bypass_subnets,
            final String tunnel_backend,
            final AppConfigs.V2RAY_CONNECTION_MODES connectionMode) {
        // Preserve the synchronous entry point for direct Java callers.
        ArrayList<String> packages = connectionMode == AppConfigs.V2RAY_CONNECTION_MODES.VPN_TUN
                ? installedBlockedApplications(context, blocked_apps) : blocked_apps;
        startPrepared(context, remark, config, packages, bypass_subnets, tunnel_backend, connectionMode);
    }

    static void startPrepared(final Context context, final String remark, final String config,
            final ArrayList<String> blocked_apps, final ArrayList<String> bypass_subnets,
            final String tunnel_backend,
            final AppConfigs.V2RAY_CONNECTION_MODES connectionMode) {
        if (!CONNECTION_LIFECYCLE.reserveStart()) {
            throw new IllegalStateException("An Xray connection is already starting or running");
        }
        AppConfigs.V2RAY_CONNECTION_MODE = connectionMode;
        final Intent start_intent;
        try {
            AppConfigs.V2RAY_CONFIG = Utilities.parseV2rayJsonFile(
                    remark, config, blocked_apps, bypass_subnets);
            if (AppConfigs.V2RAY_CONFIG == null) {
                throw new IllegalArgumentException(
                        "Xray configuration is invalid or has no inbounds array");
            }
            TunnelBackendKind backendKind = TunnelBackendKind.fromConfigValue(tunnel_backend);
            AppConfigs.V2RAY_CONFIG.TUNNEL_BACKEND = tunnel_backend;
            if (AppConfigs.V2RAY_CONNECTION_MODE == AppConfigs.V2RAY_CONNECTION_MODES.PROXY_ONLY) {
                start_intent = new Intent(context, V2rayProxyOnlyService.class);
            } else if (AppConfigs.V2RAY_CONNECTION_MODE == AppConfigs.V2RAY_CONNECTION_MODES.VPN_TUN) {
                VpnNetworkBuilder.validate(AppConfigs.V2RAY_CONFIG, backendKind);
                start_intent = new Intent(context, V2rayVPNService.class);
            } else {
                AppConfigs.V2RAY_CONFIG = null;
                throw new IllegalArgumentException("Unsupported Xray connection mode");
            }
        } catch (RuntimeException error) {
            AppConfigs.V2RAY_CONFIG = null;
            CONNECTION_LIFECYCLE.cancelStart();
            throw error;
        }
        start_intent.putExtra("COMMAND", AppConfigs.V2RAY_SERVICE_COMMANDS.START_SERVICE);
        start_intent.putExtra("V2RAY_CONFIG", AppConfigs.V2RAY_CONFIG);
        start_intent.putExtra(AppConfigs.EXTRA_APPLICATION_NAME, AppConfigs.V2RAY_CONFIG.APPLICATION_NAME);
        start_intent.putExtra(AppConfigs.EXTRA_APPLICATION_ICON, AppConfigs.V2RAY_CONFIG.APPLICATION_ICON);
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.N_MR1) {
            try {
                context.startForegroundService(start_intent);
            } catch (RuntimeException error) {
                AppConfigs.V2RAY_CONFIG = null;
                CONNECTION_LIFECYCLE.cancelStart();
                throw error;
            }
        } else {
            try {
                context.startService(start_intent);
            } catch (RuntimeException error) {
                AppConfigs.V2RAY_CONFIG = null;
                CONNECTION_LIFECYCLE.cancelStart();
                throw error;
            }
        }
    }

    static ArrayList<String> installedBlockedApplications(
            Context context, ArrayList<String> blockedApplications) {
        // A fresh snapshot keeps installs, removals and package visibility changes
        // observable at each start. Do not retain or export the device inventory.
        if (blockedApplications != null && blockedApplications.size() >= 128) {
            Set<String> visible = new HashSet<>();
            try {
                for (ApplicationInfo app : context.getPackageManager().getInstalledApplications(0)) {
                    visible.add(app.packageName);
                }
            } catch (RuntimeException unavailable) {
                visible.clear();
            }
            if (visible.contains(context.getPackageName())) {
                return BlockedApplicationFilter.installedOnly(blockedApplications,
                        visible::contains, message -> Log.w("V2rayController", message));
            }
        }
        return BlockedApplicationFilter.installedOnly(
                blockedApplications,
                packageName -> {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new java.util.concurrent.CancellationException();
                    }
                    try {
                        context.getPackageManager().getApplicationInfo(packageName, 0);
                        return true;
                    } catch (PackageManager.NameNotFoundException error) {
                        return false;
                    }
                },
                message -> Log.w("V2rayController", message));
    }

    public static void StopV2ray(final Context context) {
        if (getConnectionState() == AppConfigs.V2RAY_STATES.V2RAY_DISCONNECTED) {
            AppConfigs.V2RAY_CONFIG = null;
            return;
        }
        Intent stop_intent;
        if (AppConfigs.V2RAY_CONNECTION_MODE == AppConfigs.V2RAY_CONNECTION_MODES.PROXY_ONLY) {
            stop_intent = new Intent(context, V2rayProxyOnlyService.class);
        } else if (AppConfigs.V2RAY_CONNECTION_MODE == AppConfigs.V2RAY_CONNECTION_MODES.VPN_TUN) {
            stop_intent = new Intent(context, V2rayVPNService.class);
        } else {
            return;
        }
        // VpnService may remain system-bound after Context.stopService(). Send
        // an explicit command so the service releases the VPN interface and
        // calls stopSelf(). STOP_SERVICE never promotes foreground state.
        stop_intent.putExtra("COMMAND", AppConfigs.V2RAY_SERVICE_COMMANDS.STOP_SERVICE);
        context.startService(stop_intent);
        AppConfigs.V2RAY_CONFIG = null;
    }

    public static long getConnectedV2rayServerDelay(Context context, String url) {
        Long delay = measureConnectedDelay(context, url);
        return delay == null ? -1L : delay;
    }

    public static Long measureConnectedDelay(Context context, String url) {
        if (getConnectionState() != AppConfigs.V2RAY_STATES.V2RAY_CONNECTED) return null;
        Intent command;
        if (AppConfigs.V2RAY_CONNECTION_MODE == AppConfigs.V2RAY_CONNECTION_MODES.PROXY_ONLY) {
            command = new Intent(context, V2rayProxyOnlyService.class);
        } else if (AppConfigs.V2RAY_CONNECTION_MODE == AppConfigs.V2RAY_CONNECTION_MODES.VPN_TUN) {
            command = new Intent(context, V2rayVPNService.class);
        } else {
            return null;
        }
        return ConnectedProbe.request(context, command, url);
    }

    public static long getV2rayServerDelay(final String config, final String url) {
        return V2rayCoreManager.getInstance().getV2rayServerDelay(config, url);
    }

    public static AppConfigs.V2RAY_CONNECTION_MODES getConnectionMode() {
        return AppConfigs.V2RAY_CONNECTION_MODE;
    }

    public static AppConfigs.V2RAY_STATES getConnectionState() {
        return CONNECTION_LIFECYCLE.state();
    }

    static void onConnectionStateChanged(AppConfigs.V2RAY_STATES state) {
        CONNECTION_LIFECYCLE.update(state);
    }

    public static String getCoreVersion() {
        return Libv2ray.checkVersionX();
    }

}
