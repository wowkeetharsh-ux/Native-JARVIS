#!/usr/bin/env python3
"""Patch only the AndroidManifest.xml debuggable flag in an APK.

The APK is rebuilt as a normal debug variant (the known-good AGP packaging
path), then this script changes the binary XML boolean to false and strips
the old APK signature entries. The CI workflow must zipalign and re-sign it.
"""
from __future__ import annotations

import argparse
import copy
import os
import struct
import sys
import zipfile
from pathlib import Path
from typing import List, Optional

RES_XML_TYPE = 0x0003
RES_STRING_POOL_TYPE = 0x0001
RES_XML_START_ELEMENT_TYPE = 0x0102
NO_INDEX = 0xFFFFFFFF
TYPE_INT_BOOLEAN = 0x12
ANDROID_NS = "http://schemas.android.com/apk/res/android"


def _u8_length(data: bytes, pos: int, limit: int) -> tuple[int, int]:
    if pos >= limit:
        raise ValueError("Truncated UTF-8 string length in string pool")
    first = data[pos]
    pos += 1
    if first & 0x80:
        if pos >= limit:
            raise ValueError("Truncated extended UTF-8 string length")
        value = ((first & 0x7F) << 8) | data[pos]
        pos += 1
        return value, pos
    return first, pos


def _u16_length(data: bytes, pos: int, limit: int) -> tuple[int, int]:
    if pos + 2 > limit:
        raise ValueError("Truncated UTF-16 string length in string pool")
    first = struct.unpack_from("<H", data, pos)[0]
    pos += 2
    if first & 0x8000:
        if pos + 2 > limit:
            raise ValueError("Truncated extended UTF-16 string length")
        second = struct.unpack_from("<H", data, pos)[0]
        pos += 2
        return ((first & 0x7FFF) << 16) | second, pos
    return first, pos


def _parse_string_pool(data: bytes, offset: int, chunk_size: int, header_size: int) -> List[str]:
    if header_size < 28 or offset + chunk_size > len(data):
        raise ValueError("Invalid Android string-pool chunk")
    count, _style_count, flags, strings_start, _styles_start = struct.unpack_from(
        "<IIIII", data, offset + 8
    )
    if offset + header_size + count * 4 > offset + chunk_size:
        raise ValueError("String-pool offsets exceed chunk bounds")
    offsets = struct.unpack_from(f"<{count}I", data, offset + header_size) if count else ()
    base = offset + strings_start
    limit = offset + chunk_size
    is_utf8 = bool(flags & 0x100)
    result: List[str] = []

    for relative in offsets:
        pos = base + relative
        if pos < base or pos >= limit:
            raise ValueError("String-pool entry points outside its chunk")
        if is_utf8:
            _utf16_len, pos = _u8_length(data, pos, limit)
            byte_len, pos = _u8_length(data, pos, limit)
            end = pos + byte_len
            if end >= limit or data[end] != 0:
                raise ValueError("Invalid UTF-8 string terminator")
            result.append(data[pos:end].decode("utf-8"))
        else:
            char_len, pos = _u16_length(data, pos, limit)
            end = pos + char_len * 2
            if end + 2 > limit or data[end:end + 2] != b"\x00\x00":
                raise ValueError("Invalid UTF-16 string terminator")
            result.append(data[pos:end].decode("utf-16le"))
    return result


def patch_binary_manifest(binary_xml: bytes) -> bytes:
    """Set application android:debuggable to boolean false in binary XML."""
    if len(binary_xml) < 8:
        raise ValueError("AndroidManifest.xml is too short")
    root_type, root_header_size, root_size = struct.unpack_from("<HHI", binary_xml, 0)
    if root_type != RES_XML_TYPE or root_header_size < 8 or root_size > len(binary_xml):
        raise ValueError("Input is not a valid Android binary XML document")

    data = bytearray(binary_xml)
    strings: Optional[List[str]] = None
    patched = 0
    offset = root_header_size

    while offset < root_size:
        if offset + 8 > root_size:
            raise ValueError("Truncated XML chunk header")
        chunk_type, chunk_header_size, chunk_size = struct.unpack_from("<HHI", data, offset)
        if chunk_size < chunk_header_size or offset + chunk_size > root_size:
            raise ValueError("Invalid XML chunk size")

        if chunk_type == RES_STRING_POOL_TYPE:
            strings = _parse_string_pool(data, offset, chunk_size, chunk_header_size)

        elif chunk_type == RES_XML_START_ELEMENT_TYPE:
            if strings is None:
                raise ValueError("XML string pool was not found before start-element chunks")
            extension = offset + chunk_header_size
            if extension + 20 > offset + chunk_size:
                raise ValueError("Truncated start-element extension")
            tag_name_index = struct.unpack_from("<I", data, extension + 4)[0]
            tag_name = strings[tag_name_index] if tag_name_index < len(strings) else None

            if tag_name == "application":
                attribute_start, attribute_size, attribute_count = struct.unpack_from(
                    "<HHH", data, extension + 8
                )
                if attribute_size < 20:
                    raise ValueError("Unexpected binary XML attribute size")
                attributes = extension + attribute_start
                for index in range(attribute_count):
                    attr = attributes + index * attribute_size
                    if attr + 20 > offset + chunk_size:
                        raise ValueError("Application attribute exceeds XML chunk")
                    namespace_index, name_index = struct.unpack_from("<II", data, attr)
                    namespace = (
                        strings[namespace_index]
                        if namespace_index != NO_INDEX and namespace_index < len(strings)
                        else None
                    )
                    name = strings[name_index] if name_index < len(strings) else None

                    if namespace == ANDROID_NS and name == "debuggable":
                        # rawValue = NO_INDEX; typedValue = TYPE_INT_BOOLEAN / false.
                        struct.pack_into("<I", data, attr + 8, NO_INDEX)
                        struct.pack_into("<H", data, attr + 12, 8)
                        data[attr + 14] = 0
                        data[attr + 15] = TYPE_INT_BOOLEAN
                        struct.pack_into("<I", data, attr + 16, 0)
                        patched += 1

        offset += chunk_size

    if patched != 1:
        raise ValueError(
            f"Expected exactly one application android:debuggable attribute; patched {patched}"
        )
    return bytes(data)


def _is_signature_entry(name: str) -> bool:
    upper = name.upper()
    if not upper.startswith("META-INF/"):
        return False
    leaf = upper.rsplit("/", 1)[-1]
    return (
        leaf == "MANIFEST.MF"
        or leaf.endswith((".SF", ".RSA", ".DSA", ".EC", ".SIG"))
    )


def patch_apk(input_apk: Path, output_apk: Path) -> None:
    output_apk.parent.mkdir(parents=True, exist_ok=True)
    temporary = output_apk.with_suffix(output_apk.suffix + ".tmp")

    with zipfile.ZipFile(input_apk, "r") as source:
        try:
            manifest = source.read("AndroidManifest.xml")
        except KeyError as exc:
            raise ValueError("APK does not contain AndroidManifest.xml") from exc
        patched_manifest = patch_binary_manifest(manifest)

        with zipfile.ZipFile(temporary, "w", allowZip64=True) as target:
            target.comment = source.comment
            for info in source.infolist():
                if _is_signature_entry(info.filename):
                    continue
                payload = (
                    patched_manifest
                    if info.filename == "AndroidManifest.xml"
                    else source.read(info)
                )
                new_info = copy.copy(info)
                # zipalign will restore APK entry alignment after this rewrite.
                new_info.extra = b""
                new_info.flag_bits = 0
                target.writestr(
                    new_info,
                    payload,
                    compress_type=info.compress_type,
                    compresslevel=1,
                )

    os.replace(temporary, output_apk)


def _make_test_string_pool(strings: List[str]) -> bytes:
    entries = bytearray()
    offsets = []
    for text in strings:
        encoded = text.encode("utf-8")
        utf16_len = len(text.encode("utf-16le")) // 2
        if utf16_len >= 128 or len(encoded) >= 128:
            raise ValueError("Self-test strings must fit one-byte UTF-8 lengths")
        offsets.append(len(entries))
        entries.extend(bytes((utf16_len, len(encoded))))
        entries.extend(encoded)
        entries.append(0)

    while len(entries) % 4:
        entries.append(0)
    header_size = 28
    strings_start = header_size + 4 * len(strings)
    chunk_size = strings_start + len(entries)
    header = struct.pack(
        "<HHIIIIII",
        RES_STRING_POOL_TYPE,
        header_size,
        chunk_size,
        len(strings),
        0,
        0x100,
        strings_start,
        0,
    )
    return header + struct.pack(f"<{len(offsets)}I", *offsets) + entries


def _self_test() -> None:
    strings = [
        "manifest",
        "application",
        "debuggable",
        ANDROID_NS,
        "true",
    ]
    pool = _make_test_string_pool(strings)
    app_ext = struct.pack(
        "<IIHHHHHH",
        NO_INDEX,
        1,  # "application"
        20,  # attributeStart
        20,  # attributeSize
        1,   # attributeCount
        0,
        0,
        0,
    )
    attr = struct.pack(
        "<IIIHBBI",
        3,  # Android namespace
        2,  # "debuggable"
        4,  # raw value "true"
        8,
        0,
        TYPE_INT_BOOLEAN,
        1,
    )
    start_header = struct.pack("<HHI", RES_XML_START_ELEMENT_TYPE, 16, 16 + 20 + 20)
    start_element = start_header + struct.pack("<II", 1, NO_INDEX) + app_ext + attr
    total_size = 8 + len(pool) + len(start_element)
    xml = struct.pack("<HHI", RES_XML_TYPE, 8, total_size) + pool + start_element

    patched = patch_binary_manifest(xml)
    # Re-parse and verify the only application attribute is boolean false.
    attr_offset = 8 + len(pool) + 16 + 20
    value_type = patched[attr_offset + 15]
    value = struct.unpack_from("<I", patched, attr_offset + 16)[0]
    if value_type != TYPE_INT_BOOLEAN or value != 0:
        raise AssertionError("Self-test failed: debuggable attribute was not set to false")
    print("Binary AndroidManifest.xml patcher self-test passed.")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()

    if args.self_test:
        _self_test()
        return 0
    if args.input is None or args.output is None:
        parser.error("--input and --output are required unless --self-test is used")

    patch_apk(args.input, args.output)
    print(f"Patched AndroidManifest.xml debuggable=false: {args.output}")
    print("APK has been rewritten without its previous META-INF/APK signatures; re-sign it with apksigner.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
