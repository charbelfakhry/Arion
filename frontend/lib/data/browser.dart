/// The browser boundary: cookies, the live event source and web push. The web
/// build uses the real APIs; tests and other platforms get inert stubs.
library;

export 'browser_stub.dart' if (dart.library.js_interop) 'browser_web.dart';
