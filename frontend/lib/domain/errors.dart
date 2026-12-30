/// Failures the app shows to the client. The data layer raises them; screens
/// only read [ApiException.message].
library;

/// A failed request, with a message fit to show the client.
class ApiException implements Exception {
  const ApiException(this.status, this.message, {this.retryAfter});

  /// The HTTP status, or 0 when the server could not be reached in time.
  final int status;
  final String message;
  final Duration? retryAfter;

  bool get signedOut => status == 401;

  @override
  String toString() => message;
}
