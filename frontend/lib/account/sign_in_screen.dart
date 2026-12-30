import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/widgets.dart';
import '../state/providers.dart';
import '../style/tokens.dart';

/// The first screen for a visitor without a session: sign in, or create an
/// account.
class SignInScreen extends ConsumerStatefulWidget {
  const SignInScreen({super.key});

  @override
  ConsumerState<SignInScreen> createState() => _SignInScreenState();
}

class _SignInScreenState extends ConsumerState<SignInScreen> {
  final _form = GlobalKey<FormState>();
  final _email = TextEditingController();
  final _password = TextEditingController();
  final _name = TextEditingController();
  bool _register = false;
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _email.dispose();
    _password.dispose();
    _name.dispose();
    super.dispose();
  }

  Future<void> _submit() async {
    if (!(_form.currentState?.validate() ?? false)) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    final session = ref.read(sessionProvider.notifier);
    try {
      if (_register) {
        await session.register(
          _email.text.trim(),
          _password.text,
          _name.text.trim(),
        );
      } else {
        await session.signIn(_email.text.trim(), _password.text);
      }
    } on Object catch (e) {
      if (mounted) setState(() => _error = ErrorNotice.describe(e));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    body: DecoratedBox(
      decoration: const BoxDecoration(
        gradient: RadialGradient(
          center: Alignment(0.8, -0.9),
          radius: 1.4,
          colors: [Palette.turfDeep, Palette.night],
          stops: [0, 0.65],
        ),
      ),
      child: Center(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(Space.xl),
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 400),
            child: AutofillGroup(
              child: Form(
                key: _form,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    const Align(
                      alignment: Alignment.centerLeft,
                      child: ArionMark(size: 52),
                    ),
                    const SizedBox(height: Space.xl),
                    Text(
                      _register ? 'Create your account' : 'Welcome back',
                      style: Typo.display,
                    ),
                    const SizedBox(height: Space.s),
                    Text(
                      'Selections, live prices and speed maps for every '
                      'Australian thoroughbred meeting.',
                      style: Typo.bodyMuted,
                    ),
                    const SizedBox(height: Space.xl),
                    if (_register) ...[
                      TextFormField(
                        controller: _name,
                        decoration: const InputDecoration(
                          labelText: 'Your name',
                        ),
                        autofillHints: const [AutofillHints.name],
                        textInputAction: TextInputAction.next,
                        maxLength: 60,
                        validator: (v) => (v ?? '').trim().isEmpty
                            ? 'Enter a name to show on your account'
                            : null,
                      ),
                      const SizedBox(height: Space.s),
                    ],
                    TextFormField(
                      controller: _email,
                      decoration: const InputDecoration(labelText: 'Email'),
                      keyboardType: TextInputType.emailAddress,
                      autofillHints: const [AutofillHints.email],
                      textInputAction: TextInputAction.next,
                      validator: (v) => (v ?? '').contains('@')
                          ? null
                          : 'Enter your email address',
                    ),
                    const SizedBox(height: Space.m),
                    TextFormField(
                      controller: _password,
                      decoration: InputDecoration(
                        labelText: 'Password',
                        helperText: _register ? 'At least 10 characters' : null,
                      ),
                      obscureText: true,
                      autofillHints: [
                        _register
                            ? AutofillHints.newPassword
                            : AutofillHints.password,
                      ],
                      onFieldSubmitted: (_) => _submit(),
                      validator: (v) {
                        final p = v ?? '';
                        if (p.isEmpty) return 'Enter your password';
                        if (_register && p.length < 10) {
                          return 'Use at least 10 characters';
                        }
                        return null;
                      },
                    ),
                    if (_error != null) ...[
                      const SizedBox(height: Space.m),
                      Text(
                        _error!,
                        style: Typo.body.copyWith(color: Palette.coral),
                      ),
                    ],
                    const SizedBox(height: Space.xl),
                    FilledButton(
                      onPressed: _busy ? null : _submit,
                      child: Text(_register ? 'Create account' : 'Sign in'),
                    ),
                    const SizedBox(height: Space.m),
                    TextButton(
                      onPressed: _busy
                          ? null
                          : () => setState(() {
                              _register = !_register;
                              _error = null;
                            }),
                      child: Text(
                        _register
                            ? 'I already have an account'
                            : 'New to Arion? Create an account',
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    ),
  );
}
