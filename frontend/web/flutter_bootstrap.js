{{flutter_js}}
{{flutter_build_config}}

// No Flutter service worker: it is deprecated, and as the only worker of the
// root scope it would unregister Arion's push worker (push-sw.js).
_flutter.loader.load();
