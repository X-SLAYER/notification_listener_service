package notification.listener.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import android.app.Activity;
import android.app.Application;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.HashMap;
import java.util.Map;

import io.flutter.embedding.engine.plugins.FlutterPlugin;
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding;
import io.flutter.plugin.common.BinaryMessenger;
import io.flutter.plugin.common.MethodCall;
import io.flutter.plugin.common.MethodChannel;
import notification.listener.service.models.ActionCache;

public class NotificationListenerServicePluginTest {

    private NotificationListenerServicePlugin plugin;
    private Context context;
    private Activity activity;
    private Application application;
    private ActivityPluginBinding activityBinding;
    private MockedStatic<NotificationUtils> notificationUtils;

    @Before
    public void setUp() {
        context = mock(Context.class);
        activity = mock(Activity.class);
        application = mock(Application.class);
        when(activity.getApplication()).thenReturn(application);

        activityBinding = mock(ActivityPluginBinding.class);
        when(activityBinding.getActivity()).thenReturn(activity);

        FlutterPlugin.FlutterPluginBinding engineBinding = mock(FlutterPlugin.FlutterPluginBinding.class);
        when(engineBinding.getApplicationContext()).thenReturn(context);
        when(engineBinding.getBinaryMessenger()).thenReturn(mock(BinaryMessenger.class));

        notificationUtils = mockStatic(NotificationUtils.class);
        setPermissionGranted(false);

        plugin = new NotificationListenerServicePlugin();
        plugin.onAttachedToEngine(engineBinding);
        plugin.onAttachedToActivity(activityBinding);
    }

    @After
    public void tearDown() {
        notificationUtils.close();
        ActionCache.cachedNotifications.clear();
    }

    private void setPermissionGranted(boolean granted) {
        notificationUtils.when(() -> NotificationUtils.isPermissionGranted(any())).thenReturn(granted);
    }

    private MethodChannel.Result call(String method) {
        return call(method, null);
    }

    private MethodChannel.Result call(String method, Object arguments) {
        MethodChannel.Result result = mock(MethodChannel.Result.class);
        plugin.onMethodCall(new MethodCall(method, arguments), result);
        return result;
    }

    /** Simulates the host activity going to Settings and coming back. */
    private void leaveAndReturn() {
        plugin.onActivityPaused(activity);
        plugin.onActivityResumed(activity);
    }

    // --- activity lifecycle wiring ---

    @Test
    public void attachingToActivity_registersLifecycleCallbacks() {
        verify(application).registerActivityLifecycleCallbacks(plugin);
    }

    @Test
    public void detachingFromActivity_unregistersLifecycleCallbacks() {
        plugin.onDetachedFromActivity();
        verify(application).unregisterActivityLifecycleCallbacks(plugin);
    }

    // --- isPermissionGranted ---

    @Test
    public void isPermissionGranted_returnsCurrentState() {
        setPermissionGranted(true);
        verify(call("isPermissionGranted")).success(true);

        setPermissionGranted(false);
        verify(call("isPermissionGranted")).success(false);
    }

    // --- requestPermission ---

    @Test
    public void requestPermission_whenAlreadyGranted_returnsTrueWithoutOpeningSettings() {
        setPermissionGranted(true);

        MethodChannel.Result result = call("requestPermission");

        verify(result).success(true);
        verify(activity, never()).startActivity(any());
    }

    @Test
    public void requestPermission_withoutActivity_returnsError() {
        plugin.onDetachedFromActivity();

        MethodChannel.Result result = call("requestPermission");

        verify(result).error(eq("NO_ACTIVITY"), anyString(), isNull());
    }

    @Test
    public void requestPermission_opensSettingsWithStartActivity_notForResult() {
        MethodChannel.Result result = call("requestPermission");

        verify(activity).startActivity(any(Intent.class));
        verify(activity, never()).startActivityForResult(any(Intent.class), anyInt());
        // The Dart future stays pending until the user comes back.
        verifyNoInteractions(result);
    }

    @Test
    public void requestPermission_completesWithTrue_whenUserGrantsAndReturns() {
        MethodChannel.Result result = call("requestPermission");

        setPermissionGranted(true);
        leaveAndReturn();

        verify(result).success(true);
    }

    @Test
    public void requestPermission_completesWithFalse_whenUserReturnsWithoutGranting() {
        MethodChannel.Result result = call("requestPermission");

        leaveAndReturn();

        verify(result).success(false);
    }

    @Test
    public void requestPermission_ignoresResumeThatWasNotPrecededByPause() {
        MethodChannel.Result result = call("requestPermission");

        plugin.onActivityResumed(activity);

        verifyNoInteractions(result);
    }

    @Test
    public void requestPermission_completesOnlyOnce() {
        MethodChannel.Result result = call("requestPermission");

        leaveAndReturn();
        leaveAndReturn();

        verify(result, times(1)).success(false);
    }

    @Test
    public void requestPermission_ignoresLifecycleOfOtherActivities() {
        MethodChannel.Result result = call("requestPermission");
        Activity other = mock(Activity.class);

        plugin.onActivityPaused(other);
        plugin.onActivityResumed(other);

        verifyNoInteractions(result);
    }

    @Test
    public void requestPermission_completesAfterConfigChangeReattach() {
        MethodChannel.Result result = call("requestPermission");
        plugin.onActivityPaused(activity);

        Activity recreated = mock(Activity.class);
        when(recreated.getApplication()).thenReturn(application);
        when(activityBinding.getActivity()).thenReturn(recreated);
        plugin.onDetachedFromActivityForConfigChanges();
        plugin.onReattachedToActivityForConfigChanges(activityBinding);
        setPermissionGranted(true);
        plugin.onActivityResumed(recreated);

        verify(result).success(true);
    }

    @Test
    public void requestPermission_whenSettingsActivityMissing_returnsError() {
        doThrow(new ActivityNotFoundException()).when(activity).startActivity(any());

        MethodChannel.Result result = call("requestPermission");
        leaveAndReturn();

        verify(result).error(eq("ACTIVITY_NOT_FOUND"), anyString(), isNull());
        verify(result, never()).success(any());
    }

    @Test
    public void requestPermission_secondRequestSettlesTheFirst() {
        MethodChannel.Result first = call("requestPermission");
        MethodChannel.Result second = call("requestPermission");

        verify(first).success(false);
        verifyNoInteractions(second);

        leaveAndReturn();
        verify(second).success(false);
    }

    @Test
    public void otherMethodCalls_doNotHijackPendingPermissionResult() {
        MethodChannel.Result permission = call("requestPermission");
        MethodChannel.Result granted = call("isPermissionGranted");

        leaveAndReturn();

        verify(granted, times(1)).success(false);
        verify(permission, times(1)).success(false);
    }

    // --- sendReply ---

    @Test
    public void sendReply_withUnknownNotification_returnsErrorWithoutCrashing() {
        Map<String, Object> args = new HashMap<>();
        args.put("message", "hi");
        args.put("notificationId", 42);

        MethodChannel.Result result = call("sendReply", args);

        verify(result).error(eq("Notification"), anyString(), isNull());
        verify(result, never()).success(any());
    }

    // --- misc ---

    @Test
    public void isServiceConnected_reflectsListenerState() {
        NotificationListener.isConnected = true;
        verify(call("isServiceConnected")).success(true);
        NotificationListener.isConnected = false;
        verify(call("isServiceConnected")).success(false);
    }

    @Test
    public void unknownMethod_isNotImplemented() {
        verify(call("doesNotExist")).notImplemented();
    }
}
