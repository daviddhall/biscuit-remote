# Where the TV codes come from

`tv-codes.json` and `audio-codes.json` (in `app/src/main/assets/`) are made from the TV, soundbar and receiver files in [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB), a collection
of remote control codes recorded by many people. `tools/build_codes.py` does the work. It keeps only the numbers a remote sends, sorts
them by button, and puts remotes that share codes together.

**The MIT license of this project does not cover those two files.**

Flipper-IRDB is under [CC0](https://creativecommons.org/publicdomain/zero/1.0/) for everything added since
[commit 2319685](https://github.com/Lucaslhm/Flipper-IRDB/commit/2319685f2cbf0cd3f809609622cade14d24fb819) (August 2025). Its README says
that older commits are not covered, and most of the files used here are older.

If you recorded one of these remotes and don't want it in here, open an issue and it will be taken out.
