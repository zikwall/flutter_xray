import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_xray/flutter_xray_method_channel.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final platform = MethodChannelFlutterXray();
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  const url = 'https://probe.example/check';
  tearDown(
      () => messenger.setMockMethodCallHandler(platform.methodChannel, null));

  test('a completed probe distinguishes failure from no result', () async {
    for (final outcome in <bool?>[true, false, null]) {
      messenger.setMockMethodCallHandler(platform.methodChannel, (call) async {
        expect(call.method, 'probeConnectedServer');
        expect(call.arguments, {'url': url});
        return outcome;
      });
      expect(await platform.probeConnectedServer(url), outcome);
    }
    messenger.setMockMethodCallHandler(platform.methodChannel, null);
    expect(await platform.probeConnectedServer(url), isNull);
  });

  testWidgets('a late reply cannot resolve a different probe', (tester) async {
    final late = Completer<bool>();
    final current = Completer<bool>();
    var calls = 0;
    messenger.setMockMethodCallHandler(platform.methodChannel,
        (call) => calls++ == 0 ? late.future : current.future);
    final first = platform.probeConnectedServer(url);
    await tester.pump(const Duration(seconds: 16));
    expect(await first, isNull);
    final second = platform.probeConnectedServer(url);
    late.complete(false);
    await tester.pump();
    current.complete(true);
    await tester.pump();
    expect(await second, isTrue);
  });
}
