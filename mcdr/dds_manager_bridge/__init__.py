import json
import os
import queue
import socket
import threading
import time
import tempfile

DISCOVERY_FILE = os.path.join(tempfile.gettempdir(), 'dds-manager-mcdr-bridge.json')
PROTOCOL_VERSION = 1
HEARTBEAT_SECONDS = 10
ALLOWED_ACTIONS = {'START', 'STOP', 'RESTART'}
_bridge = None


def parse_server_properties(text):
    values = {}
    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line or line.startswith('#') or '=' not in line:
            continue
        key, value = line.split('=', 1)
        values[key.strip()] = value.strip()

    server_ip = values.get('server-ip', '')
    try:
        server_port = int(values.get('server-port', '25565'))
    except (TypeError, ValueError):
        server_port = 0
    if not 1 <= server_port <= 65535:
        server_port = 0
    return server_ip, server_port


def read_discovery_file(path=DISCOVERY_FILE):
    try:
        with open(path, 'r', encoding='utf-8') as file:
            discovery = json.load(file)
    except (OSError, ValueError):
        return None

    try:
        if discovery.get('protocol') != PROTOCOL_VERSION:
            return None
        host = discovery.get('host')
        port = int(discovery.get('port', 0))
        token = discovery.get('token')
        if host != '127.0.0.1' or not 1 <= port <= 65535 or not isinstance(token, str) or len(token) < 32:
            return None
    except (AttributeError, TypeError, ValueError):
        return None
    return {'host': host, 'port': port, 'token': token}


def read_server_endpoint(server):
    config = server.get_mcdr_config()
    working_directory = config.get('working_directory', 'server')
    if not os.path.isabs(working_directory):
        working_directory = os.path.join(os.getcwd(), working_directory)
    properties_path = os.path.join(working_directory, 'server.properties')

    try:
        with open(properties_path, 'r', encoding='utf-8') as file:
            server_ip, server_port = parse_server_properties(file.read())
    except OSError:
        server.logger.warning('DDS bridge could not read {}; backend auto-matching may fail'.format(properties_path))
        server_ip, server_port = '', 0
    return server_ip, server_port


class BridgeClient:
    def __init__(self, server):
        self.server = server
        self.stop_event = threading.Event()
        self.outgoing = queue.Queue()
        self.socket = None
        self.thread = None
        self.endpoint = read_server_endpoint(server)

    def start(self):
        self.thread = threading.Thread(target=self._run, name='DDS-MCDR-Bridge', daemon=True)
        self.thread.start()

    def stop(self):
        self.stop_event.set()
        current = self.socket
        if current is not None:
            try:
                current.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            try:
                current.close()
            except OSError:
                pass
        if self.thread is not None and self.thread is not threading.current_thread():
            self.thread.join(timeout=2)

    def event(self, name, **values):
        packet = {'type': 'event', 'event': name}
        packet.update(values)
        self.outgoing.put(packet)

    def _hello(self, token):
        server_ip, server_port = self.endpoint
        return {
            'type': 'hello',
            'protocol': PROTOCOL_VERSION,
            'token': token,
            'serverIp': server_ip,
            'serverPort': server_port,
            'running': self.server.is_server_running(),
            'startup': self.server.is_server_startup()
        }

    def _heartbeat(self):
        return {
            'type': 'heartbeat',
            'running': self.server.is_server_running(),
            'startup': self.server.is_server_startup()
        }

    @staticmethod
    def _send(sock, packet):
        data = (json.dumps(packet, separators=(',', ':')) + '\n').encode('utf-8')
        sock.sendall(data)

    @staticmethod
    def _read_line(sock, buffer, deadline):
        while '\n' not in buffer:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError('Timed out waiting for DDS bridge handshake')
            sock.settimeout(remaining)
            chunk = sock.recv(4096)
            if not chunk:
                raise ConnectionError('DDS bridge closed the connection')
            buffer += chunk.decode('utf-8')
        line, buffer = buffer.split('\n', 1)
        return line, buffer

    def _run(self):
        delay = 1
        while not self.stop_event.is_set():
            sock = None
            try:
                discovery = read_discovery_file()
                if discovery is None:
                    self.stop_event.wait(5)
                    continue

                while True:
                    try:
                        self.outgoing.get_nowait()
                    except queue.Empty:
                        break
                sock = socket.create_connection((discovery['host'], discovery['port']), timeout=5)
                self.socket = sock
                sock.settimeout(1)
                self._send(sock, self._hello(discovery['token']))
                line, buffer = self._read_line(sock, '', time.monotonic() + 10)
                response = json.loads(line)
                if response.get('type') != 'welcome':
                    raise ConnectionError(response.get('reason', 'DDS bridge rejected this MCDR instance'))
                self.server.logger.info('DDS bridge connected to Velocity as {}'.format(response.get('server', 'unknown')))
                delay = 1
                self._connected_loop(sock, buffer, discovery)
            except Exception as error:
                if not self.stop_event.is_set():
                    self.server.logger.warning('DDS bridge disconnected: {}'.format(error))
            finally:
                self.socket = None
                if sock is not None:
                    try:
                        sock.close()
                    except OSError:
                        pass
            if not self.stop_event.is_set():
                self.stop_event.wait(delay)
                delay = min(delay * 2, 5)

    def _connected_loop(self, sock, buffer, discovery):
        sock.settimeout(1)
        last_heartbeat = 0
        while not self.stop_event.is_set():
            if read_discovery_file() != discovery:
                raise ConnectionError('Velocity bridge discovery information changed')

            now = time.monotonic()
            if now - last_heartbeat >= HEARTBEAT_SECONDS:
                self._send(sock, self._heartbeat())
                last_heartbeat = now

            while True:
                try:
                    packet = self.outgoing.get_nowait()
                except queue.Empty:
                    break
                self._send(sock, packet)

            try:
                chunk = sock.recv(4096)
            except socket.timeout:
                continue
            if not chunk:
                raise ConnectionError('Velocity disconnected')
            buffer += chunk.decode('utf-8')
            while '\n' in buffer:
                line, buffer = buffer.split('\n', 1)
                if line.strip():
                    self._handle_packet(json.loads(line))

    def _handle_packet(self, packet):
        if packet.get('type') != 'command':
            return
        request_id = str(packet.get('id', ''))
        action = str(packet.get('action', '')).upper()
        if not request_id or action not in ALLOWED_ACTIONS:
            self.outgoing.put({'type': 'result', 'id': request_id, 'accepted': False, 'message': 'Unsupported action'})
            return
        if action == 'RESTART':
            threading.Thread(target=self._restart, args=(request_id,), name='DDS-MCDR-Restart', daemon=True).start()
            return

        operation = self.server.start if action == 'START' else self.server.stop
        try:
            future = self.server.schedule_task(operation)
            future.add_done_callback(lambda result: self._complete(request_id, result))
        except Exception as error:
            self.outgoing.put({'type': 'result', 'id': request_id, 'accepted': False, 'message': str(error)})

    def _restart(self, request_id):
        accepted = False
        try:
            stopped = self.server.schedule_task(self.server.stop).result(timeout=15)
            if not stopped:
                self.outgoing.put({'type': 'result', 'id': request_id, 'accepted': False, 'message': 'Server is not running'})
                return
            self.outgoing.put({'type': 'result', 'id': request_id, 'accepted': True, 'message': 'Restart accepted'})
            accepted = True
            self.server.wait_until_stop()
            started = self.server.schedule_task(self.server.start).result(timeout=15)
            if not started:
                self.event('FAILED')
        except Exception as error:
            if accepted:
                self.event('FAILED', message=str(error))
            else:
                self.outgoing.put({'type': 'result', 'id': request_id, 'accepted': False, 'message': str(error)})

    def _complete(self, request_id, future):
        try:
            accepted = bool(future.result())
            message = '' if accepted else 'MCDR rejected the operation'
        except Exception as error:
            accepted = False
            message = str(error)
        self.outgoing.put({'type': 'result', 'id': request_id, 'accepted': accepted, 'message': message})


def on_server_start(server):
    if _bridge is not None:
        _bridge.event('STARTING')


def on_server_startup(server):
    if _bridge is not None:
        _bridge.event('ONLINE')


def on_server_stop(server, return_code):
    if _bridge is not None:
        _bridge.event('OFFLINE', returnCode=return_code)


def on_mcdr_stop(server):
    if _bridge is not None:
        _bridge.stop()


def on_unload(server):
    if _bridge is not None:
        _bridge.stop()


def on_load(server, old):
    global _bridge
    if _bridge is not None:
        _bridge.stop()
    server.register_event_listener('mcdr.server_start', on_server_start)
    server.register_event_listener('mcdr.server_startup', on_server_startup)
    server.register_event_listener('mcdr.server_stop', on_server_stop)
    server.register_event_listener('mcdr.mcdr_stop', on_mcdr_stop)
    _bridge = BridgeClient(server)
    _bridge.start()
