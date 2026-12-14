import importlib.util
import json
import pathlib
import tempfile
import unittest


PLUGIN_PATH = pathlib.Path(__file__).resolve().parents[1] / 'dds_manager_bridge' / '__init__.py'
SPEC = importlib.util.spec_from_file_location('dds_manager_bridge', PLUGIN_PATH)
PLUGIN = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PLUGIN)


class ServerPropertiesTests(unittest.TestCase):
    def test_reads_server_ip_and_port(self):
        server_ip, server_port = PLUGIN.parse_server_properties(
            '# generated file\nserver-ip=127.0.0.1\nserver-port=25570\n'
        )
        self.assertEqual('127.0.0.1', server_ip)
        self.assertEqual(25570, server_port)

    def test_uses_default_port(self):
        server_ip, server_port = PLUGIN.parse_server_properties('motd=Test server\n')
        self.assertEqual('', server_ip)
        self.assertEqual(25565, server_port)

    def test_invalid_port_disables_auto_matching(self):
        server_ip, server_port = PLUGIN.parse_server_properties('server-port=invalid\n')
        self.assertEqual('', server_ip)
        self.assertEqual(0, server_port)

    def test_ignores_comments_and_splits_only_once(self):
        server_ip, server_port = PLUGIN.parse_server_properties(
            '# server-port=25500\nserver-ip=host=name\nserver-port=25566\n'
        )
        self.assertEqual('host=name', server_ip)
        self.assertEqual(25566, server_port)


class DiscoveryFileTests(unittest.TestCase):
    def read_discovery(self, payload):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / 'bridge.json'
            path.write_text(json.dumps(payload), encoding='utf-8')
            return PLUGIN.read_discovery_file(str(path))

    def test_reads_dynamic_loopback_endpoint_and_token(self):
        result = self.read_discovery({
            'protocol': PLUGIN.PROTOCOL_VERSION,
            'host': '127.0.0.1',
            'port': 49152,
            'token': 'a' * 43
        })
        self.assertEqual({
            'host': '127.0.0.1',
            'port': 49152,
            'token': 'a' * 43
        }, result)

    def test_rejects_non_loopback_host(self):
        result = self.read_discovery_file_payload(host='0.0.0.0')
        self.assertIsNone(result)

    def test_rejects_invalid_port(self):
        result = self.read_discovery_file_payload(port=70000)
        self.assertIsNone(result)

    def test_rejects_wrong_protocol_or_missing_token(self):
        self.assertIsNone(self.read_discovery_file_payload(protocol=999))
        self.assertIsNone(self.read_discovery_file_payload(token='short'))

    def test_missing_or_malformed_file_returns_none(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / 'missing.json'
            self.assertIsNone(PLUGIN.read_discovery_file(str(path)))
            path.write_text('{invalid', encoding='utf-8')
            self.assertIsNone(PLUGIN.read_discovery_file(str(path)))

    def test_rejects_non_object_discovery_data(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / 'bridge.json'
            path.write_text('[1, 2, 3]', encoding='utf-8')
            self.assertIsNone(PLUGIN.read_discovery_file(str(path)))

    def read_discovery_file_payload(self, **overrides):
        payload = {
            'protocol': PLUGIN.PROTOCOL_VERSION,
            'host': '127.0.0.1',
            'port': 49152,
            'token': 'a' * 43
        }
        payload.update(overrides)
        return self.read_discovery(payload)


if __name__ == '__main__':
    unittest.main()
