"""Build the protobuf bindings from the bundled Apache-licensed schemas."""
from pathlib import Path
import re

from grpc_tools import protoc

target = Path("nearshare/proto")
schemas = sorted(path.as_posix() for path in Path("protos").glob("*.proto"))
if not schemas or protoc.main(["protoc", "-Iprotos", f"--python_out={target}", *schemas]):
    raise SystemExit("Could not build Nearby protocol bindings")

for binding in target.glob("*_pb2.py"):
    source = binding.read_text(encoding="utf-8")
    source = re.sub(r"(?m)^import (\w+_pb2) as", r"from . import \1 as", source)
    binding.write_text(source, encoding="utf-8")
