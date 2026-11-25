import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_xray/flutter_xray.dart';

const _id = '12345678-abcd-4321-abcd-12345678abcd';
const _pin = '0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef';
const _serverName = 'vpn.example.com';

String _encodedJson(Map<String, Object?> config) =>
    base64Encode(utf8.encode(jsonEncode(config)));

Map<String, dynamic> _config(String link) =>
    jsonDecode(Xray.parseFromURL(link).getFullConfiguration())
        as Map<String, dynamic>;

Map<String, dynamic> _streamSettings(Map<String, dynamic> config) {
  final outbounds = config['outbounds'] as List<dynamic>;
  final proxy = outbounds.first as Map<String, dynamic>;
  return proxy['streamSettings'] as Map<String, dynamic>;
}

void main() {
  final ssUser = base64UrlEncode(utf8.encode('aes-128-gcm:fixture-password'));
  final tlsLinks = <String, String>{
    'VLESS':
        'vless://$_id@127.0.0.1:443?security=tls&pcs=$_pin&vcn=$_serverName',
    'Trojan':
        'trojan://fixture-password@127.0.0.1:443?pinSHA256=$_pin&vcn=$_serverName',
    'Shadowsocks':
        'ss://$ssUser@127.0.0.1:443?security=tls&pcs=$_pin&vcn=$_serverName',
    'Hysteria2': 'hy2://fixture-auth@127.0.0.1:443?pcs=$_pin&vcn=$_serverName',
    'VMess': 'vmess://${_encodedJson({
          'add': '127.0.0.1',
          'port': '443',
          'id': _id,
          'aid': '0',
          'ps': 'fixture',
          'net': 'tcp',
          'tls': 'tls',
          'sni': _serverName,
          'pinnedPeerCertSha256': _pin,
          'verifyPeerCertByName': _serverName,
        })}',
  };

  for (final entry in tlsLinks.entries) {
    test('${entry.key} preserves certificate pin and verification name', () {
      final stream = _streamSettings(_config(entry.value));
      final tls = stream['tlsSettings'] as Map<String, dynamic>;
      expect(tls['pinnedPeerCertSha256'], _pin);
      expect(tls['verifyPeerCertByName'], _serverName);
      expect(tls, isNot(contains('allowInsecure')));
    });
  }

  test('keeps XHTTP extra options while adding TLS peer verification', () {
    final extra = Uri.encodeComponent(jsonEncode({
      'headers': {'X-Profile': 'fixture'},
      'scMaxEachPostBytes': 65536,
    }));
    final config = _config(
      'vless://$_id@127.0.0.1:443?security=tls&type=xhttp'
      '&path=%2Fvpn&mode=packet-up&extra=$extra&pcs=$_pin&sni=$_serverName',
    );
    final stream = _streamSettings(config);
    final xhttp = stream['xhttpSettings'] as Map<String, dynamic>;
    expect(xhttp['path'], '/vpn');
    expect(xhttp['mode'], 'packet-up');
    expect(xhttp['extra'], {
      'headers': {'X-Profile': 'fixture'},
      'scMaxEachPostBytes': 65536,
    });

    final direct =
        (config['outbounds'] as List<dynamic>)[1] as Map<String, dynamic>;
    expect(direct['settings'], isNot(contains('domainStrategy')));
    expect(direct['streamSettings']['sockopt']['domainStrategy'], 'UseIP');
  });

  test('keeps REALITY fields separate from TLS certificate verification', () {
    final stream = _streamSettings(_config(
      'vless://$_id@127.0.0.1:443?security=reality&sni=$_serverName'
      '&pbk=fixture-key&sid=01&spx=%2Fvpn&fp=chrome&pcs=$_pin',
    ));
    expect(stream, isNot(contains('tlsSettings')));
    final reality = stream['realitySettings'] as Map<String, dynamic>;
    expect(reality['publicKey'], 'fixture-key');
    expect(reality['shortId'], '01');
    expect(reality['spiderX'], '/vpn');
    expect(reality['fingerprint'], 'chrome');
    expect(reality, isNot(contains('pinnedPeerCertSha256')));
  });

  test('keeps the Hysteria masking and timeout parameters', () {
    final mask = Uri.encodeComponent(jsonEncode({
      'udp': [
        {
          'type': 'salamander',
          'settings': {'password': 'fixture'}
        }
      ]
    }));
    final config = _config(
      'hysteria2://fixture-auth@127.0.0.1:443?fm=$mask'
      '&udp_idle_timeout=45&fp=chrome&pcs=$_pin',
    );
    final stream = _streamSettings(config);
    expect(stream['hysteriaSettings']['udpIdleTimeout'], 45);
    expect(stream['finalmask']['udp'][0]['type'], 'salamander');
    expect(stream['tlsSettings']['fingerprint'], 'chrome');
  });
}
