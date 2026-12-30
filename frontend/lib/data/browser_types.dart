export '../domain/client.dart' show PushState;

/// One server-sent event.
class LiveFrame {
  const LiveFrame(this.event, this.data);
  final String event;
  final String data;
}

/// An open live connection. The browser's EventSource reconnects by itself and
/// sends Last-Event-ID; [connected] reports each change of state.
abstract interface class LiveSource {
  Stream<LiveFrame> get frames;
  Stream<bool> get connected;
  void close();
}
