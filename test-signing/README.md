# Test signing key (test-build branch only)

The standard Android debug key (password `android`), fixed so that every test build from GitHub
Actions has the same signature and installs over the previous one (`adb install -r`). Without it,
each run makes a new key and Android refuses the update ("signatures do not match").

It only signs "Cinema test" (`local.cinema.launcher.test`), never the real Cinema. Not for the pull
request to Pieter.
