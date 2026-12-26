#!/usr/bin/env python3
"""FIELDHUB Reticulum test peer for a PC.   pip install rns
Over Wi-Fi (PC joined to the Heltec's network):   python rns_peer.py
Over LoRa (RNode plugged into the PC):            python rns_peer.py --lora COM7
Commands:  a = announce   l = list peers   s <number> <text> = send   q = quit
"""
import argparse, os, sys, tempfile, time
import RNS

ap = argparse.ArgumentParser()
ap.add_argument("--heltec", default="192.168.4.255", help="broadcast or Heltec IP")
ap.add_argument("--port", type=int, default=4242, help="local UDP port")
ap.add_argument("--heltec-port", type=int, default=4242)
ap.add_argument("--lora", help="serial port of an RNode")
ap.add_argument("--freq", type=float, default=915.0)
ap.add_argument("--bw", type=float, default=125.0)
ap.add_argument("--sf", type=int, default=8)
ap.add_argument("--cr", type=int, default=5)
ap.add_argument("--power", type=int, default=2)
args = ap.parse_args()

if args.lora:
    iface = f"""type = RNodeInterface
    enabled = yes
    port = {args.lora}
    frequency = {int(args.freq * 1e6)}
    bandwidth = {int(args.bw * 1000)}
    txpower = {args.power}
    spreadingfactor = {args.sf}
    codingrate = {args.cr}"""
else:
    iface = f"""type = UDPInterface
    enabled = yes
    listen_ip = 0.0.0.0
    listen_port = {args.port}
    forward_ip = {args.heltec}
    forward_port = {args.heltec_port}"""

cfg = tempfile.mkdtemp(prefix="fieldhub_rns_")
with open(os.path.join(cfg, "config"), "w") as f:
    f.write(f"""[reticulum]
  enable_transport = No
  share_instance = No
[logging]
  loglevel = 3
[interfaces]
  [[fieldhub]]
    {iface}
""")
RNS.Reticulum(cfg)
# Reticulum 1.6 requires "stamps" that the ESP32 library can't produce yet, and its
# config file can only switch them on, not off. Turn them off for this test tool only.
for k in ("STAMPS_ENFORCED", "LR_STAMPS_ENFORCED", "STAMP_DESTINATIONS", "STAMP_PRS",
          "STAMP_LRS", "ALWAYS_STAMP_LRS"):
    if hasattr(RNS.Transport, k):
        setattr(RNS.Transport, k, False)

idfile = os.path.join(os.path.expanduser("~"), ".fieldhub_peer_identity")
if os.path.exists(idfile):
    identity = RNS.Identity.from_file(idfile)
else:
    identity = RNS.Identity()
    identity.to_file(idfile)
inbox = RNS.Destination(identity, RNS.Destination.IN, RNS.Destination.SINGLE, "fieldhub", "node")
inbox.set_proof_strategy(RNS.Destination.PROVE_ALL)
inbox.set_packet_callback(lambda data, packet: print(f"\n<- {data.decode(errors='replace')}", flush=True))
peers = []  # (hash, name, identity)


class Heard:
    aspect_filter = "fieldhub.node"

    def received_announce(self, destination_hash, announced_identity, app_data):
        if destination_hash == inbox.hash or any(p[0] == destination_hash for p in peers):
            return
        name = (app_data or b"?").decode(errors="replace")
        peers.append((destination_hash, name, announced_identity))
        print(f"\nheard #{len(peers)} {name} {destination_hash.hex()}", flush=True)
        inbox.announce(app_data=b"PC-peer")  # so it can reply without a manual announce


RNS.Transport.register_announce_handler(Heard())
time.sleep(1)
inbox.announce(app_data=b"PC-peer")
print(f"my hash {inbox.hash.hex()}\n{__doc__.split('Commands:')[1].strip()}", flush=True)

while True:
    try:
        line = input("> ").strip()
    except (EOFError, KeyboardInterrupt):
        break
    if line == "q":
        break
    elif line == "a":
        inbox.announce(app_data=b"PC-peer")
    elif line == "l":
        for i, (h, name, _) in enumerate(peers, 1):
            print(i, name, h.hex())
    elif line.startswith("s "):
        try:
            _, num, text = line.split(" ", 2)
            if int(num) < 1:
                raise ValueError
            who = peers[int(num) - 1][2]
        except (ValueError, IndexError):
            print("usage: s <peer number> <text>")
            continue
        out = RNS.Destination(who, RNS.Destination.OUT, RNS.Destination.SINGLE, "fieldhub", "node")
        receipt = RNS.Packet(out, text.encode()[:200]).send()
        if not receipt:
            print("send failed")
            continue
        receipt.set_timeout(30)
        receipt.set_delivery_callback(lambda r: print("\ndelivered", flush=True))
        receipt.set_timeout_callback(lambda r: print("\nno proof (timeout)", flush=True))
