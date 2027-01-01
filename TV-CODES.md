# Where the TV codes come from

`tv-codes.json` and `audio-codes.json` (in `app/src/main/assets/`) are made from the TV, soundbar and receiver files in [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB), a collection
of remote control codes recorded by many people. `tools/build_codes.py` does the work. It keeps only the numbers a remote sends, sorts
them by button, and puts remotes that share codes together.

The MIT license of this project covers our code, not those two files. For the codes, see [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB) and its license.

Thanks to everyone who recorded their remotes.
