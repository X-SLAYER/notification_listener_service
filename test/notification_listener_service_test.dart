import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:notification_listener_service/notification_event.dart';
import 'package:notification_listener_service/notification_listener_service.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const MethodChannel methodChannel =
      MethodChannel('x-slayer/notifications_channel');

  final List<MethodCall> calls = [];

  void mockChannel(Future<Object?>? Function(MethodCall call) handler) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(methodChannel, (MethodCall call) {
      calls.add(call);
      return handler(call);
    });
  }

  Map<String, Object?> notificationMap({
    int id = 7,
    bool canReply = true,
  }) =>
      {
        'id': id,
        'canReply': canReply,
        'haveExtraPicture': true,
        'hasRemoved': false,
        'packageName': 'com.example.chat',
        'title': 'Alice',
        'content': 'Hello',
        'onGoing': true,
        'postTime': 1700000000000,
        'notificationExtrasPicture': Uint8List.fromList([1, 2]),
        'largeIcon': Uint8List.fromList([3]),
        'appIcon': Uint8List.fromList([4]),
      };

  setUp(() {
    calls.clear();
    mockChannel((call) async {
      switch (call.method) {
        case 'requestPermission':
        case 'isPermissionGranted':
          return true;
        default:
          return null;
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(methodChannel, null);
  });

  group('requestPermission', () {
    test('returns true when the platform grants permission', () async {
      expect(await NotificationListenerService.requestPermission(), isTrue);
      expect(calls.single.method, 'requestPermission');
    });

    test('returns false when the platform reports not granted', () async {
      mockChannel((_) async => false);
      expect(await NotificationListenerService.requestPermission(), isFalse);
    });

    test('returns false when the platform returns null', () async {
      mockChannel((_) async => null);
      expect(await NotificationListenerService.requestPermission(), isFalse);
    });

    test('returns false on PlatformException (e.g. NO_ACTIVITY)', () async {
      mockChannel((_) async => throw PlatformException(code: 'NO_ACTIVITY'));
      expect(await NotificationListenerService.requestPermission(), isFalse);
    });

    test('returns false on PlatformException (ACTIVITY_NOT_FOUND)', () async {
      mockChannel(
          (_) async => throw PlatformException(code: 'ACTIVITY_NOT_FOUND'));
      expect(await NotificationListenerService.requestPermission(), isFalse);
    });
  });

  group('isPermissionGranted', () {
    test('returns the platform value', () async {
      expect(await NotificationListenerService.isPermissionGranted(), isTrue);
      mockChannel((_) async => false);
      expect(await NotificationListenerService.isPermissionGranted(), isFalse);
    });

    test('returns false on PlatformException', () async {
      mockChannel((_) async => throw PlatformException(code: 'ERR'));
      expect(await NotificationListenerService.isPermissionGranted(), isFalse);
    });
  });

  group('getActiveNotifications', () {
    test('maps platform maps to ServiceNotificationEvent', () async {
      mockChannel((_) async => [notificationMap(id: 1), notificationMap(id: 2)]);

      final result = await NotificationListenerService.getActiveNotifications();

      expect(result.map((e) => e.id), [1, 2]);
      expect(result.first.packageName, 'com.example.chat');
    });

    test('returns an empty list on PlatformException', () async {
      mockChannel(
          (_) async => throw PlatformException(code: 'ServiceUnavailable'));
      expect(await NotificationListenerService.getActiveNotifications(),
          isEmpty);
    });
  });

  group('ServiceNotificationEvent.fromMap', () {
    test('reads every field', () {
      final event = ServiceNotificationEvent.fromMap(notificationMap());

      expect(event.id, 7);
      expect(event.canReply, isTrue);
      expect(event.haveExtraPicture, isTrue);
      expect(event.hasRemoved, isFalse);
      expect(event.packageName, 'com.example.chat');
      expect(event.title, 'Alice');
      expect(event.content, 'Hello');
      expect(event.onGoing, isTrue);
      expect(event.timestamp, 1700000000000);
      expect(event.extrasPicture, [1, 2]);
      expect(event.largeIcon, [3]);
      expect(event.appIcon, [4]);
    });

    test('applies defaults for missing optional fields', () {
      final event =
          ServiceNotificationEvent.fromMap({'haveExtraPicture': false});

      expect(event.id, 0);
      expect(event.canReply, isFalse);
      expect(event.hasRemoved, isFalse);
      expect(event.packageName, '');
      expect(event.title, '');
      expect(event.content, '');
      expect(event.onGoing, isFalse);
      expect(event.timestamp, 0);
      expect(event.extrasPicture, isNull);
      expect(event.largeIcon, isNull);
      expect(event.appIcon, isNull);
    });

    test('humanTime converts the post time', () {
      final event = ServiceNotificationEvent.fromMap(notificationMap());
      expect(event.humanTime,
          DateTime.fromMillisecondsSinceEpoch(1700000000000));
    });
  });

  group('ServiceNotificationEvent.sendReply', () {
    test('sends message and notification id to the platform', () async {
      mockChannel((_) async => true);
      final event = ServiceNotificationEvent.fromMap(notificationMap(id: 42));

      expect(await event.sendReply('hi'), isTrue);
      expect(calls.single.method, 'sendReply');
      expect(calls.single.arguments, {'message': 'hi', 'notificationId': 42});
    });

    test('returns false when the platform returns null', () async {
      mockChannel((_) async => null);
      final event = ServiceNotificationEvent.fromMap(notificationMap());
      expect(await event.sendReply('hi'), isFalse);
    });

    test('throws without calling the platform when not replyable', () async {
      final event =
          ServiceNotificationEvent.fromMap(notificationMap(canReply: false));

      expect(() => event.sendReply('hi'), throwsException);
      expect(calls, isEmpty);
    });

    test('rethrows platform errors', () async {
      mockChannel((_) async => throw PlatformException(code: 'Notification'));
      final event = ServiceNotificationEvent.fromMap(notificationMap());

      expect(() => event.sendReply('hi'), throwsA(isA<PlatformException>()));
    });
  });
}
