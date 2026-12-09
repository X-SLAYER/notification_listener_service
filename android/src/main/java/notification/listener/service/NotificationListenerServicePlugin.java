package notification.listener.service;

import static notification.listener.service.NotificationUtils.isPermissionGranted;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.util.Log;
import android.content.ActivityNotFoundException;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import io.flutter.embedding.engine.plugins.FlutterPlugin;
import io.flutter.embedding.engine.plugins.activity.ActivityAware;
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding;
import io.flutter.plugin.common.EventChannel;
import io.flutter.plugin.common.MethodCall;
import io.flutter.plugin.common.MethodChannel;
import io.flutter.plugin.common.MethodChannel.MethodCallHandler;
import io.flutter.plugin.common.MethodChannel.Result;
import notification.listener.service.models.Action;
import notification.listener.service.models.ActionCache;

import java.util.List;
import java.util.Map;

public class NotificationListenerServicePlugin implements FlutterPlugin, ActivityAware, MethodCallHandler, EventChannel.StreamHandler, Application.ActivityLifecycleCallbacks {

    private static final String CHANNEL_TAG = "x-slayer/notifications_channel";
    private static final String EVENT_TAG = "x-slayer/notifications_event";

    private MethodChannel channel;
    private EventChannel eventChannel;
    private NotificationReceiver notificationReceiver;
    private Context context;
    private Activity mActivity;

    // Result of an in-flight requestPermission call, completed when the user returns
    // from the settings screen (i.e. when the host activity resumes).
    private Result pendingPermissionResult;
    private boolean awaitingSettingsReturn = false;

    @Override
    public void onAttachedToEngine(@NonNull FlutterPluginBinding flutterPluginBinding) {
        context = flutterPluginBinding.getApplicationContext();
        channel = new MethodChannel(flutterPluginBinding.getBinaryMessenger(), CHANNEL_TAG);
        channel.setMethodCallHandler(this);
        eventChannel = new EventChannel(flutterPluginBinding.getBinaryMessenger(), EVENT_TAG);
        eventChannel.setStreamHandler(this);
    }

    @Override
    public void onMethodCall(@NonNull MethodCall call, @NonNull Result result) {
        if (call.method.equals("isPermissionGranted")) {
            result.success(isPermissionGranted(context));
        } else if (call.method.equals("requestPermission")) {
            requestPermission(result);
        } else if (call.method.equals("sendReply")) {
            final String message = call.argument("message");
            final int notificationId = call.argument("notificationId");

            final Action action = ActionCache.cachedNotifications.get(notificationId);
            if (action == null) {
                result.error("Notification", "Can't find this cached notification", null);
                return;
            }
            try {
                action.sendReply(context, message);
                result.success(true);
            } catch (PendingIntent.CanceledException e) {
                result.success(false);
                e.printStackTrace();
            }
        } else if (call.method.equals("isServiceConnected")) {
            // Verificar si el listener está conectado
            result.success(NotificationListener.isConnected);
        } else if (call.method.equals("getConnectionStatus")) {
            // Obtener estado detallado de conexión
            java.util.HashMap<String, Object> status = new java.util.HashMap<>();
            status.put("isConnected", NotificationListener.isConnected);
            status.put("lastConnectedTime", NotificationListener.lastConnectedTime);
            status.put("lastDisconnectedTime", NotificationListener.lastDisconnectedTime);
            result.success(status);
        } else if (call.method.equals("reconnectService")) {
            // Forzar reconexión del servicio (Toggle del Componente)
            try {
                Log.i("NotificationPlugin", "🔄 Solicitando reconexión desde Flutter...");
                NotificationListener.reconnectService(context);
                
                // Esperar un poco y devolver el nuevo estado
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    result.success(true);
                }, 500);
            } catch (Exception e) {
                Log.e("NotificationPlugin", "Error en reconnectService: " + e.getMessage());
                result.error("RECONNECT_ERROR", e.getMessage(), null);
            }
        } else if (call.method.equals("forceRequestRebind")) {
            // Solicitar rebind usando la API oficial de Android (API 24+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                try {
                    ComponentName componentName = new ComponentName(context, NotificationListener.class);
                    NotificationListenerService.requestRebind(componentName);
                    Log.i("NotificationPlugin", "🔄 requestRebind ejecutado correctamente");
                    result.success(true);
                } catch (Exception e) {
                    Log.e("NotificationPlugin", "Error en forceRequestRebind: " + e.getMessage());
                    result.error("REBIND_ERROR", e.getMessage(), null);
                }
            } else {
                result.error("API_LEVEL", "requestRebind requiere API 24+", null);
            }
        } else if (call.method.equals("getActiveNotifications")) {
            NotificationListener service = NotificationListener.getInstance();
            if (service != null) {
                List<Map<String, Object>> notifications = service.getActiveNotificationData();
                result.success(notifications);
            } else {
                result.error("ServiceUnavailable", "NotificationService not running", null);
            }
        }
        else {
            result.notImplemented();
        }
    }

    private void requestPermission(@NonNull Result result) {
        if (isPermissionGranted(context)) {
            result.success(true);
            return;
        }
        if (mActivity == null) {
            result.error("NO_ACTIVITY", "requestPermission requires a foreground activity", null);
            return;
        }

        completePendingPermissionResult();

        Intent intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        try {
            pendingPermissionResult = result;
            awaitingSettingsReturn = false;
            mActivity.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            pendingPermissionResult = null;
            Log.e("NotificationPlugin", "ActivityNotFoundException: " + e.getMessage());
            result.error("ACTIVITY_NOT_FOUND", "No activity found to handle notification listener settings", null);
        }
    }

    private void completePendingPermissionResult() {
        if (pendingPermissionResult != null) {
            Result r = pendingPermissionResult;
            pendingPermissionResult = null;
            awaitingSettingsReturn = false;
            r.success(isPermissionGranted(context));
        }
    }

    @Override
    public void onDetachedFromEngine(@NonNull FlutterPluginBinding binding) {
        channel.setMethodCallHandler(null);
        eventChannel.setStreamHandler(null);
    }

    @Override
    public void onAttachedToActivity(@NonNull ActivityPluginBinding binding) {
        this.mActivity = binding.getActivity();
        mActivity.getApplication().registerActivityLifecycleCallbacks(this);
    }

    @Override
    public void onDetachedFromActivityForConfigChanges() {
        onDetachedFromActivity();
    }

    @Override
    public void onReattachedToActivityForConfigChanges(@NonNull ActivityPluginBinding binding) {
        onAttachedToActivity(binding);
    }

    @Override
    public void onDetachedFromActivity() {
        if (mActivity != null) {
            mActivity.getApplication().unregisterActivityLifecycleCallbacks(this);
        }
        this.mActivity = null;
    }

    // --- Application.ActivityLifecycleCallbacks: detect the return from settings ---

    @Override
    public void onActivityPaused(@NonNull Activity activity) {
        if (activity == mActivity && pendingPermissionResult != null) {
            awaitingSettingsReturn = true;
        }
    }

    @Override
    public void onActivityResumed(@NonNull Activity activity) {
        if (activity == mActivity && awaitingSettingsReturn) {
            completePendingPermissionResult();
        }
    }

    @Override
    public void onActivityCreated(@NonNull Activity activity, Bundle savedInstanceState) {}

    @Override
    public void onActivityStarted(@NonNull Activity activity) {}

    @Override
    public void onActivityStopped(@NonNull Activity activity) {}

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {}

    @Override
    public void onActivityDestroyed(@NonNull Activity activity) {}
    @SuppressLint("WrongConstant")
    @Override
    public void onListen(Object arguments, EventChannel.EventSink events) {
        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(NotificationConstants.INTENT);
        notificationReceiver = new NotificationReceiver(events);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            context.registerReceiver(notificationReceiver, intentFilter, Context.RECEIVER_NOT_EXPORTED);
        }else{
            context.registerReceiver(notificationReceiver, intentFilter);
        }
        Intent listenerIntent = new Intent(context, NotificationReceiver.class);
        context.startService(listenerIntent);
        Log.i("NotificationPlugin", "Started the notifications tracking service.");
    }

    @Override
    public void onCancel(Object arguments) {
        context.unregisterReceiver(notificationReceiver);
        notificationReceiver = null;
    }
}
