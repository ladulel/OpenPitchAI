#!/usr/bin/env node
'use strict';
// Minimal zip writer (deflate, no dependencies) used to build the upload bundles for cPanel.
//   node scripts/zip.js <out.zip> <baseDir> <entry>...      entries are files or folders relative to baseDir
const fs = require('fs');
const path = require('path');
const zlib = require('zlib');

const CRC = new Int32Array(256).map((_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c; });
const crc32 = (buf) => { let c = -1; for (let i = 0; i < buf.length; i++) c = CRC[(c ^ buf[i]) & 0xff] ^ (c >>> 8); return (c ^ -1) >>> 0; };

function collect(base, rel, out, skip) {
  const abs = path.join(base, rel);
  const st = fs.statSync(abs);
  if (st.isDirectory()) { for (const n of fs.readdirSync(abs).sort()) if (!skip(n)) collect(base, path.join(rel, n), out, skip); }
  else out.push(rel.split(path.sep).join('/'));
}

function zip(outFile, base, entries, skip = (n) => n === 'node_modules' || n === 'release' || n === '.DS_Store') {
  const files = [];
  for (const e of entries) if (fs.existsSync(path.join(base, e))) collect(base, e, files, skip);
  const chunks = [], central = [];
  let offset = 0;
  const dosTime = 0x0000, dosDate = ((2026 - 1980) << 9) | (1 << 5) | 1; // fixed date: reproducible bundles
  for (const name of files) {
    const data = fs.readFileSync(path.join(base, name));
    const comp = zlib.deflateRawSync(data, { level: 9 });
    const useDeflate = comp.length < data.length;
    const body = useDeflate ? comp : data;
    const nameBuf = Buffer.from(name, 'utf8');
    const crc = crc32(data);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0); local.writeUInt16LE(20, 4); local.writeUInt16LE(0x0800, 6);
    local.writeUInt16LE(useDeflate ? 8 : 0, 8); local.writeUInt16LE(dosTime, 10); local.writeUInt16LE(dosDate, 12);
    local.writeUInt32LE(crc, 14); local.writeUInt32LE(body.length, 18); local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(nameBuf.length, 26); local.writeUInt16LE(0, 28);
    chunks.push(local, nameBuf, body);
    const cen = Buffer.alloc(46);
    cen.writeUInt32LE(0x02014b50, 0); cen.writeUInt16LE(0x031e, 4); cen.writeUInt16LE(20, 6); cen.writeUInt16LE(0x0800, 8);
    cen.writeUInt16LE(useDeflate ? 8 : 0, 10); cen.writeUInt16LE(dosTime, 12); cen.writeUInt16LE(dosDate, 14);
    cen.writeUInt32LE(crc, 16); cen.writeUInt32LE(body.length, 20); cen.writeUInt32LE(data.length, 24);
    cen.writeUInt16LE(nameBuf.length, 28); cen.writeUInt32LE((0o100644 << 16) >>> 0, 38); cen.writeUInt32LE(offset, 42);
    central.push(cen, nameBuf);
    offset += 30 + nameBuf.length + body.length;
  }
  const cenBuf = Buffer.concat(central);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(files.length, 8); end.writeUInt16LE(files.length, 10);
  end.writeUInt32LE(cenBuf.length, 12); end.writeUInt32LE(offset, 16);
  fs.mkdirSync(path.dirname(outFile), { recursive: true });
  fs.writeFileSync(outFile, Buffer.concat([...chunks, cenBuf, end]));
  return files;
}

module.exports = { zip };

if (require.main === module) {
  const [out, base, ...entries] = process.argv.slice(2);
  if (!out || !base || !entries.length) { console.error('usage: zip.js <out.zip> <baseDir> <entry>...'); process.exit(2); }
  const files = zip(path.resolve(out), path.resolve(base), entries);
  console.log(`${out}: ${files.length} files, ${Math.round(fs.statSync(out).size / 1024)} KB`);
}
