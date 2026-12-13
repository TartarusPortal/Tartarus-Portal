#!/usr/bin/env python3
"""Tartarus: separate SoftEther TLS SNI from the dial address (CI patch).

Chain mode (Sweden/Aether » FreeGate) dials a local forwarder at
127.0.0.1:<ephemeral>, which relays through the transport engine's
SOCKS to the real FreeGate host. The module used the dial host for
everything, so the TLS ClientHello carried SNI "127.0.0.1" — and the
VPN Gate server never answered (Matin's 2026-12-13 phone log: probe
ok, relay established, 214 B up, 0 B down, EOF ~1 s, on two different
servers; direct connect to the same servers works, where SNI is the
server's own host/IP string).

This adds ConnectionConfig.tlsServerName / tlsServerPort (null =
direct, unchanged): ConnectionController reports them as the server
host name/port in ClientInfo, and the native connect uses
conn->server_host_name for the TLS SNI (SSL_set_tlsext_host_name via
ssl_connect) while the TCP socket still dials serverHost:serverPort.
Only the CI working copy is patched; the submodule stays pristine.
Fails loudly unless every replacement count matches exactly.
"""
import sys
from pathlib import Path

CONFIG = Path(
    "V2rayNG/softether/src/main/java/vn/unlimit/softether/model/ConnectionConfig.kt"
)
CONTROLLER = Path(
    "V2rayNG/softether/src/main/java/vn/unlimit/softether/controller/ConnectionController.kt"
)
PROTOCOL = Path(
    "V2rayNG/softether/src/main/cpp/softether-core/src/proto/softether_protocol.c"
)

# (path, old, new, expected_count)
PATCHES = [
    (
        CONFIG,
        "    val fullDuplex: Boolean? = null\n",
        "    val fullDuplex: Boolean? = null,\n"
        "    // Tartarus Portal: TLS SNI / reported server identity when the\n"
        "    // dial address differs (chain forwarder 127.0.0.1). Null = use\n"
        "    // serverHost/serverPort (direct, unchanged).\n"
        "    val tlsServerName: String? = null,\n"
        "    val tlsServerPort: Int? = null\n",
        1,
    ),
    (
        CONFIG,
        """        fullDuplex = parcel.readByte().let { b ->
            when (b) {
                0.toByte() -> null
                1.toByte() -> true
                else -> false
            }
        }
""",
        """        fullDuplex = parcel.readByte().let { b ->
            when (b) {
                0.toByte() -> null
                1.toByte() -> true
                else -> false
            }
        },
        tlsServerName = parcel.readString(),
        tlsServerPort = parcel.readInt().takeIf { it > 0 }
""",
        1,
    ),
    (
        CONFIG,
        """        parcel.writeByte(when (fullDuplex) {
            null -> 0
            true -> 1
            false -> 2
        })
""",
        """        parcel.writeByte(when (fullDuplex) {
            null -> 0
            true -> 1
            false -> 2
        })
        parcel.writeString(tlsServerName)
        parcel.writeInt(tlsServerPort ?: 0)
""",
        1,
    ),
    (
        CONTROLLER,
        "            serverIp = java.net.InetAddress.getByName(config.serverHost).hostAddress ?: \"0.0.0.0\"",
        "            serverIp = java.net.InetAddress.getByName(config.tlsServerName ?: config.serverHost).hostAddress ?: \"0.0.0.0\"",
        1,
    ),
    (
        CONTROLLER,
        "            serverHostName = config.serverHost,",
        "            serverHostName = config.tlsServerName ?: config.serverHost,",
        1,
    ),
    (
        CONTROLLER,
        "            serverPort = config.serverPort\n",
        "            serverPort = config.tlsServerPort ?: config.serverPort\n",
        1,
    ),
    (
        PROTOCOL,
        "perform_tls_handshake(conn, connect_host)",
        "perform_tls_handshake(conn, conn->server_host_name[0] ? conn->server_host_name : connect_host)",
        2,
    ),
    (
        PROTOCOL,
        "ssl_connect(ssl_ctx, fd, conn->server_ip)",
        "ssl_connect(ssl_ctx, fd, conn->server_host_name[0] ? conn->server_host_name : conn->server_ip)",
        1,
    ),
]


def main() -> int:
    texts = {}
    for path, old, new, expected in PATCHES:
        text = texts.get(path)
        if text is None:
            text = path.read_text(encoding="utf-8")
        n = text.count(old)
        if n != expected:
            print(
                f"ERROR: expected {expected} occurrence(s) in {path}, found {n}: {old[:80]!r}",
                file=sys.stderr,
            )
            return 1
        texts[path] = text.replace(old, new)
    for path, text in texts.items():
        path.write_text(text, encoding="utf-8")
    print("Patched SoftEther TLS SNI override (config + controller + native)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
