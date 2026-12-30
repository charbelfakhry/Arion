import 'dart:async';
import 'dart:convert';
import 'dart:js_interop';
import 'dart:js_interop_unsafe';

import 'package:web/web.dart' as web;

import 'browser_types.dart';

export 'browser_types.dart';

String? readCookie(String name) {
  for (final part in web.document.cookie.split(';')) {
    final eq = part.indexOf('=');
    if (eq > 0 && part.substring(0, eq).trim() == name) {
      return Uri.decodeComponent(part.substring(eq + 1).trim());
    }
  }
  return null;
}

/// Leaves the app for [url] (Stripe's Checkout or billing portal).
void navigate(Uri url) => web.window.location.assign(url.toString());

/// The app was opened by Stripe's Checkout success redirect.
bool returnedFromCheckout() =>
    Uri.base.queryParameters['checkout'] == 'success';

/// Drops the success marker from the address, so a reload does not repeat it.
void forgetCheckoutReturn() {
  final u = Uri.base;
  final clean = u.replace(
    queryParameters: {...u.queryParameters}..remove('checkout'),
  );
  final query = clean.query.isEmpty ? '' : '?${clean.query}';
  web.window.history.replaceState(
    null,
    '',
    '${clean.path}$query${u.hasFragment ? '#${u.fragment}' : ''}',
  );
}

LiveSource openLive(String url, List<String> events) =>
    _EventSource(url, events);

class _EventSource implements LiveSource {
  _EventSource(String url, List<String> events)
    : _source = web.EventSource(url) {
    for (final name in events) {
      _source.addEventListener(
        name,
        ((web.MessageEvent e) {
          final data = e.data;
          if (data.isA<JSString>()) {
            _frames.add(LiveFrame(name, (data as JSString).toDart));
          }
        }).toJS,
      );
    }
    _source.onopen = ((web.Event _) => _state.add(true)).toJS;
    _source.onerror = ((web.Event _) => _state.add(false)).toJS;
  }

  final web.EventSource _source;
  final _frames = StreamController<LiveFrame>.broadcast();
  final _state = StreamController<bool>.broadcast();

  @override
  Stream<LiveFrame> get frames => _frames.stream;
  @override
  Stream<bool> get connected => _state.stream;

  @override
  void close() {
    _source.close();
    _frames.close();
    _state.close();
  }
}

bool get _pushCapable =>
    web.window.isSecureContext &&
    web.window.navigator.has('serviceWorker') &&
    web.window.has('PushManager') &&
    web.window.has('Notification');

const _worker = 'push-sw.js';

Future<web.ServiceWorkerRegistration> _registration() =>
    web.window.navigator.serviceWorker.register(_worker.toJS).toDart;

Future<PushState> pushState() async {
  if (!_pushCapable) return PushState.unsupported;
  if (web.Notification.permission == 'denied') return PushState.blocked;
  final reg = await web.window.navigator.serviceWorker.getRegistration().toDart;
  if (reg == null) return PushState.off;
  final sub = await reg.pushManager.getSubscription().toDart;
  return sub == null ? PushState.off : PushState.on;
}

Future<String?> subscribePush(String vapidKey) async {
  if (!_pushCapable) return null;
  final permission = (await web.Notification.requestPermission().toDart).toDart;
  if (permission != 'granted') return null;
  final reg = await _registration();
  await web.window.navigator.serviceWorker.ready.toDart;
  final key = base64Url.decode(base64Url.normalize(vapidKey));
  final sub = await reg.pushManager
      .subscribe(
        web.PushSubscriptionOptionsInit(
          userVisibleOnly: true,
          applicationServerKey: key.toJS,
        ),
      )
      .toDart;
  return _stringify(sub);
}

Future<String?> unsubscribePush() async {
  if (!_pushCapable) return null;
  final reg = await web.window.navigator.serviceWorker.getRegistration().toDart;
  final sub = await reg?.pushManager.getSubscription().toDart;
  if (sub == null) return null;
  final endpoint = sub.endpoint;
  await sub.unsubscribe().toDart;
  return endpoint;
}

@JS('JSON.stringify')
external JSString _jsonStringify(JSAny value);

String _stringify(web.PushSubscription sub) =>
    _jsonStringify(sub.toJSON()).toDart;
