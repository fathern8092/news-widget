"""Sign a release on an isolated runner using the repository's original RSA key."""
import base64
import datetime as dt
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization as ser
from cryptography.hazmat.primitives.asymmetric import rsa

# SHA-256 of the SubjectPublicKeyInfo, recorded when the key was provisioned.
PUBLIC_KEY_ID = "a65bf8dbea72f12e541102916bd75ad423827635d7e0b12f349a65d25e1ea40b"


def certificate(key):
    public = key.public_key()
    der = public.public_bytes(ser.Encoding.DER, ser.PublicFormat.SubjectPublicKeyInfo)
    if not isinstance(key, rsa.RSAPrivateKey) or hashlib.sha256(der).hexdigest() != PUBLIC_KEY_ID:
        raise ValueError("Unexpected Android signing key")

    # Android compares certificates byte for byte. Keep this exact subject, serial,
    # validity period, encoding and deterministic RSA PKCS#1 v1.5 signature forever.
    name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "Headlines")])
    return (x509.CertificateBuilder()
            .subject_name(name).issuer_name(name).serial_number(1)
            .not_valid_before(dt.datetime(2026, 1, 1, tzinfo=dt.timezone.utc))
            .not_valid_after(dt.datetime(2070, 1, 1, tzinfo=dt.timezone.utc))
            .public_key(public).sign(key, hashes.SHA256()).public_bytes(ser.Encoding.DER))


def main():
    raw = base64.b64decode(os.environ.pop("HEADLINES_SIGNING_KEY"), validate=True)
    cert = certificate(ser.load_der_private_key(raw, password=None))
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "35.0.0"
    code = int(os.environ["HEADLINES_VERSION"])
    apk = Path("unsigned/app-release-unsigned.apk")
    metadata = subprocess.check_output([tools / "aapt", "dump", "badging", apk], text=True)
    expected = f"package: name='uk.co.fathern.headlines' versionCode='{code}' versionName='1.0.{code}'"
    if not metadata.startswith(expected) or "application-debuggable" in metadata:
        raise ValueError("Unexpected package, version or build type")

    with tempfile.TemporaryDirectory(dir=os.environ["RUNNER_TEMP"]) as folder:
        keyfile, certfile = Path(folder) / "key.der", Path(folder) / "cert.der"
        keyfile.write_bytes(raw)
        certfile.write_bytes(cert)
        subprocess.run([tools / "apksigner", "sign", "--key", keyfile, "--cert", certfile,
                        "--v4-signing-enabled", "false", "--out", "Headlines.apk", apk], check=True)
    subprocess.run([tools / "apksigner", "verify", "--verbose", "--print-certs", "Headlines.apk"], check=True)


if __name__ == "__main__":
    main()
