#!/usr/bin/env python3
"""Keep opt-in developer helpers out of PostgreSQL's auto-run init directory."""
from pathlib import Path
import unittest

SCRIPT = Path(__file__).resolve().parents[1]


class BootstrapEntrypointsTest(unittest.TestCase):
    def test_only_schema_is_an_automatic_init_entrypoint(self):
        suffixes = ('.sh', '.sql', '.sql.gz', '.sql.xz', '.sql.zst')
        automatic = sorted(p.name for p in SCRIPT.iterdir()
                           if p.is_file() and p.name.endswith(suffixes))
        self.assertEqual(['schema.sql'], automatic)

    def test_manual_helpers_are_explicitly_opt_in(self):
        for name in ('export-spam-demo.sh', 'run-spam-manual.sh'):
            with self.subTest(name=name):
                self.assertTrue((SCRIPT / 'manual' / name).is_file())
                self.assertFalse((SCRIPT / name).exists())


if __name__ == '__main__':
    unittest.main()
