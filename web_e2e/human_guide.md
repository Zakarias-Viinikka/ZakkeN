# Running one test

From the `web_e2e` folder:

    ./local_cargo.sh run -- -k test_010

Everything after `--` goes to pytest, so `-k test_010` picks the test by name. Put `HEADLESS=1` in front to run without browser windows.
