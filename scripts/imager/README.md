# Raspberry Pi Imager's OS list schema

`os-list-schema.json` is a copy of `doc/json-schema/os-list-schema.json` from
[raspberrypi/rpi-imager](https://github.com/raspberrypi/rpi-imager) (commit `4f15f487e2f2f82f41dcf6a53ed98910b17f85b9`,
6 July 2026; unchanged in Imager 2.0.12), Copyright (C) 2020 Raspberry Pi Ltd, under the Apache License 2.0
(<http://www.apache.org/licenses/LICENSE-2.0>). It is unchanged.

`scripts/test_imager_manifest.py` checks the repository file that `scripts/imager_manifest.py` writes against it,
when the `jsonschema` package is installed. To take a newer copy, download the file from the same path and
record the commit here.
