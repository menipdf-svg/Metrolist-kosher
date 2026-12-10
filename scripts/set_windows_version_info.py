#!/usr/bin/env python3
"""Rewrites StringFileInfo strings of the RT_VERSION resource of a Windows PE file in place.

The jpackage launcher keeps its file name (Metrolist.exe) because the updater and the installer look for it,
but Explorer and Task Manager read the product name from this resource. Only the bytes of the version
resource and its resource-directory size field (and the PE checksum, when one is set) change. The file
length, every section, the icons and the manifest stay byte-identical, which this script verifies before it
exits. Any failure is fatal so a build never ships an unpatched or damaged launcher.

Usage: set_windows_version_info.py FILE KEY=VALUE [KEY=VALUE ...]
"""

import os
import stat
import struct
import sys
import time

RT_VERSION = 16
STRING_TABLE_KEYS_REQUIRED = ("ProductName", "FileDescription")


class PatchError(Exception):
    pass


def align4(value):
    return (value + 3) & ~3


class Pe:
    def __init__(self, data):
        self.data = data
        if data[:2] != b"MZ":
            raise PatchError("not a PE file (missing MZ header)")
        self.pe_offset = struct.unpack_from("<I", data, 0x3C)[0]
        if data[self.pe_offset:self.pe_offset + 4] != b"PE\0\0":
            raise PatchError("not a PE file (missing PE signature)")
        file_header = self.pe_offset + 4
        section_count, = struct.unpack_from("<H", data, file_header + 2)
        optional_size, = struct.unpack_from("<H", data, file_header + 16)
        self.optional = file_header + 20
        magic, = struct.unpack_from("<H", data, self.optional)
        if magic == 0x10B:
            directories = self.optional + 96
        elif magic == 0x20B:
            directories = self.optional + 112
        else:
            raise PatchError("unknown optional header magic 0x%x" % magic)
        self.checksum_offset = self.optional + 64
        self.resource_rva, self.resource_size = struct.unpack_from("<II", data, directories + 2 * 8)
        _, certificate_size = struct.unpack_from("<II", data, directories + 4 * 8)
        if certificate_size:
            raise PatchError("file is Authenticode signed; patching would invalidate the signature")
        if not self.resource_rva:
            raise PatchError("file has no resource directory")
        sections = self.optional + optional_size
        self.sections = []
        for index in range(section_count):
            base = sections + index * 40
            virtual_size, virtual_address, raw_size, raw_pointer = struct.unpack_from("<IIII", data, base + 8)
            self.sections.append((virtual_address, max(virtual_size, raw_size), raw_pointer, raw_size))

    def rva_to_offset(self, rva):
        for virtual_address, size, raw_pointer, raw_size in self.sections:
            if virtual_address <= rva < virtual_address + size:
                offset = raw_pointer + rva - virtual_address
                return offset
        raise PatchError("RVA 0x%x is outside every section" % rva)

    def read_directory(self, base, relative):
        offset = base + relative
        named, ids = struct.unpack_from("<HH", self.data, offset + 12)
        entries = []
        for index in range(named + ids):
            name_or_id, target = struct.unpack_from("<II", self.data, offset + 16 + index * 8)
            entries.append((name_or_id, target))
        return entries

    def version_data_entries(self):
        """Returns file offsets of the IMAGE_RESOURCE_DATA_ENTRY structures of every RT_VERSION resource."""
        base = self.rva_to_offset(self.resource_rva)
        found = []
        for type_id, type_target in self.read_directory(base, 0):
            if type_id != RT_VERSION or not type_target & 0x80000000:
                continue
            for _, name_target in self.read_directory(base, type_target & 0x7FFFFFFF):
                if not name_target & 0x80000000:
                    raise PatchError("unexpected RT_VERSION layout")
                for _, language_target in self.read_directory(base, name_target & 0x7FFFFFFF):
                    if language_target & 0x80000000:
                        raise PatchError("unexpected RT_VERSION layout")
                    found.append(base + language_target)
        return found


def read_node(blob, offset, end):
    """Reads one VS_VERSIONINFO-style node; returns (key, value_length, value_type, value_start, children_start, node_end)."""
    if offset + 6 > end:
        raise PatchError("truncated version node")
    length, value_length, node_type = struct.unpack_from("<HHH", blob, offset)
    node_end = offset + length
    if length < 8 or node_end > end:
        raise PatchError("invalid version node length")
    key_start = offset + 6
    key_end = key_start
    while key_end + 2 <= node_end and blob[key_end:key_end + 2] != b"\0\0":
        key_end += 2
    if key_end + 2 > node_end:
        raise PatchError("unterminated version node key")
    key = blob[key_start:key_end].decode("utf-16-le")
    value_start = align4(key_end + 2)
    return key, value_length, node_type, value_start, node_end


def encode_node(key, node_type, value, value_length, children=b""):
    """Encodes a node. value_length is in WORDs for text nodes and bytes for binary nodes."""
    header_key = key.encode("utf-16-le") + b"\0\0"
    body = struct.pack("<HH", 0, 0)  # placeholder for wLength, wValueLength
    body += struct.pack("<H", node_type) + header_key
    body += b"\0" * (align4(len(body)) - len(body))
    body += value
    if children:
        body += b"\0" * (align4(len(body)) - len(body))
        body += children
    total = len(body)
    return struct.pack("<HH", total, value_length) + body[4:]


def parse_children(blob, start, end):
    children = []
    offset = align4(start)
    while offset + 6 <= end:
        length, = struct.unpack_from("<H", blob, offset)
        if length == 0:
            break
        children.append((offset, offset + length))
        offset = align4(offset + length)
    return children


def rewrite_version_blob(blob, updates):
    """Returns (new_blob, final_values) for a VS_VERSIONINFO blob with updated StringFileInfo strings."""
    root_key, root_value_length, _, root_value_start, root_end = read_node(blob, 0, len(blob))
    if root_key != "VS_VERSION_INFO":
        raise PatchError("RT_VERSION root key is %r" % root_key)
    fixed = blob[root_value_start:root_value_start + root_value_length]
    if root_value_length and struct.unpack_from("<I", fixed, 0)[0] != 0xFEEF04BD:
        raise PatchError("VS_FIXEDFILEINFO signature mismatch")
    children_start = align4(root_value_start + root_value_length)
    new_children = b""
    final_values = {}
    seen_string_file_info = False
    for child_start, child_end in parse_children(blob, children_start, root_end):
        key, _, _, value_start, _ = read_node(blob, child_start, child_end)
        if key != "StringFileInfo":
            new_children += b"\0" * (align4(len(new_children)) - len(new_children)) + blob[child_start:child_end]
            continue
        seen_string_file_info = True
        tables = b""
        for table_start, table_end in parse_children(blob, value_start, child_end):
            table_key, _, _, table_value_start, _ = read_node(blob, table_start, table_end)
            strings = {}
            order = []
            for string_start, string_end in parse_children(blob, table_value_start, table_end):
                string_key, string_value_length, _, string_value_start, _ = read_node(blob, string_start, string_end)
                text = blob[string_value_start:string_value_start + string_value_length * 2].decode("utf-16-le")
                strings[string_key] = text.rstrip("\0")
                order.append(string_key)
            for required in STRING_TABLE_KEYS_REQUIRED:
                if required not in strings:
                    raise PatchError("string table %s has no %s" % (table_key, required))
            for update_key, update_value in updates.items():
                if update_key not in strings:
                    order.append(update_key)
                strings[update_key] = update_value
            encoded = b""
            for string_key in order:
                value = (strings[string_key] + "\0").encode("utf-16-le")
                string_node = encode_node(string_key, 1, value, len(value) // 2)
                encoded += b"\0" * (align4(len(encoded)) - len(encoded)) + string_node
            table_node = encode_node(table_key, 1, b"", 0, encoded)
            tables += b"\0" * (align4(len(tables)) - len(tables)) + table_node
            final_values[table_key] = dict(strings)
        info_node = encode_node("StringFileInfo", 1, b"", 0, tables)
        new_children += b"\0" * (align4(len(new_children)) - len(new_children)) + info_node
    if not seen_string_file_info:
        raise PatchError("version resource has no StringFileInfo")
    new_blob = encode_node("VS_VERSION_INFO", 0, fixed, root_value_length, new_children)
    return new_blob, final_values


def pe_checksum(data, checksum_offset):
    """Standard PE checksum (16-bit folded sum of DWORDs, checksum field treated as zero, plus file length)."""
    padded = data + b"\0" * (-len(data) % 4)
    total = 0
    for index in range(0, len(padded), 4):
        if index == checksum_offset:
            continue
        total += struct.unpack_from("<I", padded, index)[0]
        total = (total & 0xFFFFFFFF) + (total >> 32)
    total = (total & 0xFFFF) + (total >> 16)
    total = (total & 0xFFFF) + (total >> 16)
    return (total + len(data)) & 0xFFFFFFFF


def read_strings(data):
    """Independent read-back used for verification: every StringTable of every RT_VERSION resource."""
    pe = Pe(data)
    result = []
    for entry in pe.version_data_entries():
        rva, size, _, _ = struct.unpack_from("<IIII", data, entry)
        start = pe.rva_to_offset(rva)
        blob = data[start:start + size]
        _, value_length, _, value_start, end = read_node(blob, 0, len(blob))
        for child_start, child_end in parse_children(blob, align4(value_start + value_length), end):
            key, _, _, value_start2, _ = read_node(blob, child_start, child_end)
            if key != "StringFileInfo":
                continue
            for table_start, table_end in parse_children(blob, value_start2, child_end):
                table_key, _, _, table_value_start, _ = read_node(blob, table_start, table_end)
                values = {}
                for string_start, string_end in parse_children(blob, table_value_start, table_end):
                    string_key, string_value_length, _, string_value_start, _ = read_node(blob, string_start, string_end)
                    values[string_key] = blob[string_value_start:string_value_start + string_value_length * 2].decode("utf-16-le").rstrip("\0")
                result.append((table_key, values))
    return result


def patch(data, updates):
    original = bytes(data)
    pe = Pe(data)
    entries = pe.version_data_entries()
    if not entries:
        raise PatchError("file has no RT_VERSION resource")
    expected = {}
    for entry in entries:
        rva, size, _, _ = struct.unpack_from("<IIII", data, entry)
        start = pe.rva_to_offset(rva)
        if start + size > len(data):
            raise PatchError("version resource extends past the end of the file")
        new_blob, expected = rewrite_version_blob(bytes(data[start:start + size]), updates)
        if len(new_blob) > size:
            raise PatchError("new version resource (%d bytes) does not fit in the old one (%d bytes)" % (len(new_blob), size))
        data[start:start + len(new_blob)] = new_blob
        data[start + len(new_blob):start + size] = b"\0" * (size - len(new_blob))
        struct.pack_into("<I", data, entry + 4, len(new_blob))
    if struct.unpack_from("<I", data, pe.checksum_offset)[0]:
        struct.pack_into("<I", data, pe.checksum_offset, pe_checksum(bytes(data), pe.checksum_offset))

    # Verification: same length, and only the version resource, its size field and the checksum differ.
    if len(data) != len(original):
        raise PatchError("file length changed")
    allowed = [(pe.checksum_offset, pe.checksum_offset + 4)]
    for entry in entries:
        rva, size, _, _ = struct.unpack_from("<IIII", original, entry)
        start = pe.rva_to_offset(rva)
        allowed.append((entry + 4, entry + 8))
        allowed.append((start, start + size))
    for index in range(len(data)):
        if data[index] != original[index] and not any(low <= index < high for low, high in allowed):
            raise PatchError("unexpected change at file offset 0x%x" % index)
    tables = read_strings(bytes(data))
    if not tables:
        raise PatchError("no string table after patching")
    for table_key, values in tables:
        for key, value in updates.items():
            if values.get(key) != value:
                raise PatchError("%s/%s is %r after patching, expected %r" % (table_key, key, values.get(key), value))
    return tables


def main(argv):
    if len(argv) < 3:
        print(__doc__, file=sys.stderr)
        return 2
    path = argv[1]
    updates = {}
    for argument in argv[2:]:
        key, separator, value = argument.partition("=")
        if not separator or not key or not value:
            print("invalid argument %r, expected KEY=VALUE" % argument, file=sys.stderr)
            return 2
        updates[key] = value
    with open(path, "rb") as handle:
        data = bytearray(handle.read())
    try:
        tables = patch(data, updates)
    except PatchError as error:
        print("set_windows_version_info: %s: %s" % (path, error), file=sys.stderr)
        return 1
    # jpackage can leave the launcher read-only, and antivirus may briefly hold it open, so clear the attribute
    # and retry a few times before giving up.
    original_mode = os.stat(path).st_mode
    os.chmod(path, original_mode | stat.S_IWRITE)
    for attempt in range(5):
        try:
            with open(path, "r+b") as handle:
                handle.write(data)
            break
        except PermissionError:
            if attempt == 4:
                raise
            time.sleep(1.0)
    os.chmod(path, original_mode)
    for table_key, values in tables:
        print("%s: %s" % (path, table_key))
        for key in sorted(values):
            print("  %s = %s" % (key, values[key]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
