import json
import os
from pathlib import Path
import unittest
import zipfile
import zipimport


ROOT = Path(__file__).resolve().parents[2]


@unittest.skipUnless(os.environ.get('DDS_MCDR_PACKAGE'), 'Run after building the archive')
class PackedBridgeTests(unittest.TestCase):
    def test_archive_version_and_entrypoint(self):
        version = next(line.split('=', 1)[1].strip()
                       for line in (ROOT / 'gradle.properties').read_text(encoding='utf-8').splitlines()
                       if line.startswith('version='))
        package = Path(os.environ['DDS_MCDR_PACKAGE'])
        self.assertEqual(f'DDS-Manager-Bridge-{version}.mcdr', package.name)
        with zipfile.ZipFile(package) as archive:
            metadata = json.loads(archive.read('mcdreforged.plugin.json'))
            self.assertEqual('dds_manager_bridge', metadata['id'])
            self.assertEqual(version, metadata['version'])
            self.assertEqual('>=2.14.0', metadata['dependencies']['mcdreforged'])
            self.assertEqual((ROOT / 'LICENSE').read_bytes(), archive.read('LICENSE'))
            self.assertEqual((ROOT / 'mcdr/dds_manager_bridge/__init__.py').read_bytes(),
                             archive.read('dds_manager_bridge/__init__.py'))
            self.assertIsNone(archive.testzip())

        importer = zipimport.zipimporter(str(package))
        namespace = {}
        exec(importer.get_code(metadata['id']), namespace)
        self.assertEqual(1, namespace['PROTOCOL_VERSION'])
        for hook in ('on_load', 'on_unload', 'on_server_start', 'on_server_startup', 'on_server_stop', 'on_mcdr_stop'):
            self.assertTrue(callable(namespace[hook]), hook)

        bundle = package.with_name(f'DDS-Manager-{version}-test.zip')
        with zipfile.ZipFile(bundle) as archive:
            self.assertEqual(package.read_bytes(), archive.read(f'mcdr/plugins/{package.name}'))
            self.assertEqual((ROOT / f'build/libs/DDS-Manager-{version}.jar').read_bytes(),
                             archive.read(f'velocity/plugins/DDS-Manager-{version}.jar'))
            self.assertFalse(any(name.endswith('/dm_mcdr_bridge.py') for name in archive.namelist()))
