"""Parchea la expresión regular de versión de OpenSSL en oscrypto 1.3.0 para OpenSSL 3.0.10+ en Linux."""

from pathlib import Path
import oscrypto


def patch_oscrypto() -> None:
    openssl_dir = Path(oscrypto.__file__).resolve().parent / "_openssl"
    old_single_digit = r"\\d\\.\\d\\.\\d"
    new_multi_digit = r"\\d+\\.\\d+\\.\\d+"
    old_single_alt = r"\d\.\d\.\d"
    new_multi_alt = r"\d+\.\d+\.\d+"

    patched_files = 0
    for filename in ("_libcrypto_cffi.py", "_libcrypto_ctypes.py"):
        target = openssl_dir / filename
        if not target.is_file():
            continue
        text = target.read_text(encoding="utf-8")
        updated = text.replace(old_single_digit, new_multi_digit).replace(
            old_single_alt, new_multi_alt
        )
        if updated != text:
            target.write_text(updated, encoding="utf-8")
            patched_files += 1
            print(f"Patched {target}")

    print(f"oscrypto patch complete (files patched: {patched_files})")


if __name__ == "__main__":
    patch_oscrypto()
