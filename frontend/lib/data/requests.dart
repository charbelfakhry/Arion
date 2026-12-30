import '../domain/client.dart';
import '../domain/racing.dart';

/// Request bodies, mirroring the server's request DTOs (`AccountDto`,
/// `BlackbookDto`, `AlertDto`). Each knows its own JSON; repositories send
/// them and never build maps by hand. Null fields are left out, which the
/// server reads as "unchanged".
sealed class ApiRequest {
  const ApiRequest();
  Map<String, Object?> toJson();
}

final class SignInRequest extends ApiRequest {
  const SignInRequest(this.email, this.password);
  final String email;
  final String password;

  @override
  Map<String, Object?> toJson() => {'email': email, 'password': password};
}

final class RegisterRequest extends ApiRequest {
  const RegisterRequest(this.email, this.password, this.displayName);
  final String email;
  final String password;
  final String displayName;

  @override
  Map<String, Object?> toJson() => {
    'email': email,
    'password': password,
    'displayName': displayName,
  };
}

final class ProfileChange extends ApiRequest {
  const ProfileChange({this.displayName, this.notifySelections});
  final String? displayName;
  final bool? notifySelections;

  @override
  Map<String, Object?> toJson() => {
    'displayName': ?displayName,
    'notifySelections': ?notifySelections,
  };
}

final class PasswordChange extends ApiRequest {
  const PasswordChange(this.current, this.next);
  final String current;
  final String next;

  @override
  Map<String, Object?> toJson() => {'current': current, 'next': next};
}

/// Confirms a destructive action, such as closing the account.
final class PasswordConfirm extends ApiRequest {
  const PasswordConfirm(this.password);
  final String password;

  @override
  Map<String, Object?> toJson() => {'password': password};
}

final class FollowRequest extends ApiRequest {
  const FollowRequest(this.type, this.subjectId, {this.note});
  final SubjectType type;
  final int subjectId;
  final String? note;

  @override
  Map<String, Object?> toJson() => {
    'type': type.name,
    'subjectId': subjectId,
    'note': ?note,
  };
}

/// Changes a blackbook entry; a blank note clears it.
final class EntryChange extends ApiRequest {
  const EntryChange({this.note, this.alerts});
  final String? note;
  final AlertPrefs? alerts;

  @override
  Map<String, Object?> toJson() => {
    'note': ?note,
    if (alerts case final a?)
      'alerts': {
        'entry': a.entry,
        'scratch': a.scratch,
        'firming': a.firming,
        'jump': a.jump,
        'result': a.result,
      },
  };
}

/// Marks the given alerts read, or every alert up to and including [upTo].
final class MarkRead extends ApiRequest {
  const MarkRead.ids(List<int> this.ids) : upTo = null;
  const MarkRead.upTo(int this.upTo) : ids = null;
  final List<int>? ids;
  final int? upTo;

  @override
  Map<String, Object?> toJson() => {'ids': ?ids, 'upTo': ?upTo};
}

final class PushEndpoint extends ApiRequest {
  const PushEndpoint(this.endpoint);
  final String endpoint;

  @override
  Map<String, Object?> toJson() => {'endpoint': endpoint};
}

/// The browser's own `PushSubscription.toJSON()`, sent on as it is.
final class PushSubscriptionRequest extends ApiRequest {
  const PushSubscriptionRequest(this.subscription);
  final Map<String, Object?> subscription;

  @override
  Map<String, Object?> toJson() => subscription;
}
