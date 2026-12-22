#!/usr/bin/env python3
import importlib.util
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).with_name('tick-tps-gate.py')
spec = importlib.util.spec_from_file_location('gate', SCRIPT)
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)
ARM = '[12:00:00 INFO]: [cimtest_heavy] load armed: msPerTick=10 ticks=600\n'
DONE = '[12:00:30 INFO]: [cimtest_heavy] load done: ticks=600 overMsTotal=600 avgOverMsPerTick=1.00\n'
CAD = ('[12:01:00 INFO]: [cimtest_heavy] load cadence: ticks=600 gaps=599'
       ' periodTotalMs=29962 avgPeriodMsPerTick=50.02 maxPeriodMs=51.10\n')


class Gate(unittest.TestCase):
    def test_complete_measurement(self):
        self.assertEqual(gate.measure(ARM + DONE + CAD), (50.02, 51.1))

    def test_missing_malformed_or_unrelated_evidence(self):
        for text in ('', '[other] load done: no measurements', ARM,
                     ARM + DONE, ARM + CAD, DONE + CAD,
                     ARM + '[cimtest_heavy] load done: ticks=600',
                     ARM.replace('10 ticks', '1 ticks') + DONE + CAD,
                     ARM + DONE.replace('ticks=600', 'ticks=1') + CAD,
                     ARM + ARM + DONE + CAD, ARM + DONE + CAD + CAD,
                     ARM + CAD + DONE, ARM + DONE + CAD.replace('gaps=599', 'gaps=598'),
                     ARM + DONE + CAD.replace('ticks=600', 'ticks=601')):
            with self.subTest(text=text), self.assertRaises(ValueError):
                gate.measure(text)

    def test_invalid_or_inconsistent_values(self):
        for replacement in (('avgPeriodMsPerTick=50.02', 'avgPeriodMsPerTick=NaN'),
                            ('avgPeriodMsPerTick=50.02', 'avgPeriodMsPerTick=inf'),
                            ('avgPeriodMsPerTick=50.02', 'avgPeriodMsPerTick=-1'),
                            ('maxPeriodMs=51.10', 'maxPeriodMs=NaN'),
                            ('maxPeriodMs=51.10', 'maxPeriodMs=-0.5'),
                            # 29962/599 = 50.0200.. reads 50.02; 30050/599 = 50.17 does not.
                            ('periodTotalMs=29962 avgPeriodMsPerTick=50.02',
                             'periodTotalMs=30050 avgPeriodMsPerTick=50.02'),
                            ('overMsTotal=600 avgOverMsPerTick=1.00',
                             'overMsTotal=1206 avgOverMsPerTick=1.00')):
            with self.subTest(replacement=replacement), self.assertRaises(ValueError):
                gate.measure((ARM + DONE + CAD).replace(*replacement))

    def test_producer_rounding(self):
        # periodTotalMs=29944 truncated; avg=round(29944xxx/599,2)=49.99.
        self.assertEqual(gate.measure(ARM + DONE + CAD.replace(
            'periodTotalMs=29962 avgPeriodMsPerTick=50.02',
            'periodTotalMs=29944 avgPeriodMsPerTick=49.99')), (49.99, 51.1))

    def test_cli_enforces_budget_and_missing_evidence(self):
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / 'boot.log'
            for text, expected in ((ARM + DONE + CAD, 0),
                                   (ARM + DONE + CAD.replace(
                                       'periodTotalMs=29962 avgPeriodMsPerTick=50.02',
                                       'periodTotalMs=31148 avgPeriodMsPerTick=52.00'), 0),
                                   (ARM + DONE + CAD.replace(
                                       'periodTotalMs=29962 avgPeriodMsPerTick=50.02',
                                       'periodTotalMs=31154 avgPeriodMsPerTick=52.01'), 1),
                                   (ARM + DONE, 1),
                                   ('[other] load done', 1)):
                with self.subTest(text=text):
                    log.write_text(text)
                    result = subprocess.run([sys.executable, str(SCRIPT), str(log)], capture_output=True)
                    self.assertEqual(result.returncode, expected, result.stdout + result.stderr)


if __name__ == '__main__':
    unittest.main()
