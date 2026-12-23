//! Lector de APKs para el instalador/gestor.
//!
//! Abre .apk, .apks y .xapk (paquetes con splits), extrae el
//! AndroidManifest.xml binario (formato AXML) y saca: paquete, versión,
//! SDK mínimo/objetivo, permisos y etiqueta. Así Kotlin puede mostrar la
//! ficha antes de instalar y saber qué splits meter en la sesión de PackageInstaller.

use serde::Serialize;
use std::fs::File;
use std::io::{Read, Seek};
use std::path::Path;

#[derive(Clone, Debug, Default, Serialize, PartialEq)]
pub struct ApkInfo {
    /// "apk" o "bundle" (.apks/.xapk con varios APK dentro)
    pub kind: String,
    pub package: String,
    pub version_code: i64,
    pub version_name: String,
    pub min_sdk: i32,
    pub target_sdk: i32,
    pub label: Option<String>,
    pub label_res: Option<u32>,
    pub permissions: Vec<String>,
    /// En bundles: nombres de las entradas .apk que hay que instalar juntas.
    pub splits: Vec<String>,
    pub size_bytes: u64,
}

pub fn inspect(path: &Path) -> Result<ApkInfo, String> {
    let size = std::fs::metadata(path).map_err(|e| e.to_string())?.len();
    let file = File::open(path).map_err(|e| format!("No se pudo abrir: {e}"))?;
    let mut zip = zip::ZipArchive::new(file).map_err(|_| "No es un APK/ZIP válido".to_string())?;

    if zip.by_name("AndroidManifest.xml").is_ok() {
        let mut info = manifest_from_zip(&mut zip)?;
        info.kind = "apk".into();
        info.size_bytes = size;
        return Ok(info);
    }

    // Bundle: buscamos los .apk internos y leemos el base.
    let mut splits: Vec<String> = (0..zip.len())
        .filter_map(|i| zip.by_index(i).ok().map(|f| f.name().to_string()))
        .filter(|n| n.to_ascii_lowercase().ends_with(".apk"))
        .collect();
    if splits.is_empty() {
        return Err("El archivo no contiene AndroidManifest.xml ni APKs".into());
    }
    splits.sort();
    let base = splits
        .iter()
        .find(|n| {
            let l = n.to_ascii_lowercase();
            l.ends_with("base.apk") || l.ends_with("base-master.apk")
        })
        .or_else(|| splits.iter().find(|n| !n.contains("config.") && !n.contains("split_")))
        .unwrap_or(&splits[0])
        .clone();

    // El APK base se extrae a un archivo: en juegos pesa cientos de MB y en memoria Android mataría al launcher.
    let tmp = path.with_extension("base.tmp");
    let parsed = (|| {
        let mut out = File::create(&tmp).map_err(|e| e.to_string())?;
        std::io::copy(&mut zip.by_name(&base).map_err(|e| e.to_string())?, &mut out).map_err(|e| e.to_string())?;
        let file = File::open(&tmp).map_err(|e| e.to_string())?;
        manifest_from_zip(&mut zip::ZipArchive::new(file).map_err(|e| e.to_string())?)
    })();
    let _ = std::fs::remove_file(&tmp);
    let mut info: ApkInfo = parsed?;
    info.kind = "bundle".into();
    info.splits = splits;
    info.size_bytes = size;
    Ok(info)
}

fn manifest_from_zip<R: Read + Seek>(zip: &mut zip::ZipArchive<R>) -> Result<ApkInfo, String> {
    let mut buf = Vec::new();
    zip.by_name("AndroidManifest.xml")
        .map_err(|_| "Falta AndroidManifest.xml".to_string())?
        .read_to_end(&mut buf)
        .map_err(|e| e.to_string())?;
    parse_manifest(&buf)
}

// ---------- Parser AXML (Android binary XML) ----------

const RES_STRING_POOL: u16 = 0x0001;
const RES_XML: u16 = 0x0003;
const RES_XML_START_ELEMENT: u16 = 0x0102;
const RES_XML_RESOURCE_MAP: u16 = 0x0180;

const TYPE_REFERENCE: u8 = 0x01;
const TYPE_STRING: u8 = 0x03;
const TYPE_INT_DEC: u8 = 0x10;
const TYPE_INT_HEX: u8 = 0x11;

// IDs de atributos android:* (por si el nombre está ofuscado/vacío en el pool)
const ATTR_LABEL: u32 = 0x0101_0001;
const ATTR_NAME: u32 = 0x0101_0003;
const ATTR_MIN_SDK: u32 = 0x0101_020c;
const ATTR_VERSION_CODE: u32 = 0x0101_021b;
const ATTR_VERSION_NAME: u32 = 0x0101_021c;
const ATTR_TARGET_SDK: u32 = 0x0101_0270;

fn u16_at(b: &[u8], o: usize) -> Option<u16> {
    b.get(o..o + 2).map(|s| u16::from_le_bytes([s[0], s[1]]))
}
fn u32_at(b: &[u8], o: usize) -> Option<u32> {
    b.get(o..o + 4).map(|s| u32::from_le_bytes([s[0], s[1], s[2], s[3]]))
}

fn read_string_pool(b: &[u8], start: usize) -> Option<Vec<String>> {
    let header_size = u16_at(b, start + 2)? as usize;
    let count = u32_at(b, start + 8)? as usize;
    let flags = u32_at(b, start + 16)?;
    let strings_start = u32_at(b, start + 20)? as usize;
    let utf8 = flags & 0x100 != 0;
    let mut out = Vec::with_capacity(count.min(100_000));
    for i in 0..count {
        let off = u32_at(b, start + header_size + i * 4)? as usize;
        let mut p = start + strings_start + off;
        let s = if utf8 {
            // longitud utf16 (1-2 bytes) y luego longitud utf8 (1-2 bytes)
            let skip = |p: &mut usize| -> Option<usize> {
                let a = *b.get(*p)? as usize;
                *p += 1;
                if a & 0x80 != 0 {
                    let c = *b.get(*p)? as usize;
                    *p += 1;
                    Some(((a & 0x7f) << 8) | c)
                } else {
                    Some(a)
                }
            };
            skip(&mut p)?;
            let len = skip(&mut p)?;
            String::from_utf8_lossy(b.get(p..p + len)?).into_owned()
        } else {
            let mut len = u16_at(b, p)? as usize;
            p += 2;
            if len & 0x8000 != 0 {
                len = ((len & 0x7fff) << 16) | u16_at(b, p)? as usize;
                p += 2;
            }
            let raw = b.get(p..p.checked_add(len.checked_mul(2)?)?)?; // longitud falsa: error, no un bucle de miles de millones
            let units: Vec<u16> = raw.chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect();
            String::from_utf16_lossy(&units)
        };
        out.push(s);
    }
    Some(out)
}

struct Attr {
    name: String,
    res_id: u32,
    raw: Option<String>,
    data_type: u8,
    data: u32,
}

impl Attr {
    fn is(&self, name: &str, id: u32) -> bool {
        self.res_id == id || self.name == name
    }
    fn as_string(&self, pool: &[String]) -> Option<String> {
        match self.data_type {
            TYPE_STRING => pool.get(self.data as usize).cloned(),
            _ => self.raw.clone(),
        }
    }
    fn as_int(&self, pool: &[String]) -> Option<i64> {
        match self.data_type {
            TYPE_INT_DEC | TYPE_INT_HEX => Some(self.data as i64),
            TYPE_STRING => pool.get(self.data as usize)?.parse().ok(),
            _ => None,
        }
    }
}

pub fn parse_manifest(b: &[u8]) -> Result<ApkInfo, String> {
    let bad = || "AndroidManifest.xml dañado o no binario".to_string();
    if u16_at(b, 0) != Some(RES_XML) {
        return Err(bad());
    }
    let mut pool: Vec<String> = Vec::new();
    let mut res_map: Vec<u32> = Vec::new();
    let mut info = ApkInfo::default();
    let mut pos = u16_at(b, 2).ok_or_else(bad)? as usize;

    while pos + 8 <= b.len() {
        let ty = u16_at(b, pos).ok_or_else(bad)?;
        let header_size = u16_at(b, pos + 2).ok_or_else(bad)? as usize;
        let size = u32_at(b, pos + 4).ok_or_else(bad)? as usize;
        if size < 8 || pos + size > b.len() {
            break;
        }
        match ty {
            RES_STRING_POOL => pool = read_string_pool(b, pos).ok_or_else(bad)?,
            RES_XML_RESOURCE_MAP => {
                res_map = (0..size.saturating_sub(header_size) / 4)
                    .filter_map(|i| u32_at(b, pos + header_size + i * 4))
                    .collect();
            }
            RES_XML_START_ELEMENT => {
                let ext = pos + header_size;
                let name_idx = u32_at(b, ext + 4).ok_or_else(bad)? as usize;
                let attr_start = u16_at(b, ext + 8).ok_or_else(bad)? as usize;
                let attr_size = u16_at(b, ext + 10).ok_or_else(bad)? as usize;
                let attr_count = u16_at(b, ext + 12).ok_or_else(bad)? as usize;
                let tag = pool.get(name_idx).cloned().unwrap_or_default();
                let attrs: Vec<Attr> = (0..attr_count)
                    .filter_map(|i| {
                        let a = ext + attr_start + i * attr_size;
                        let n = u32_at(b, a + 4)? as usize;
                        let raw = u32_at(b, a + 8)?;
                        Some(Attr {
                            name: pool.get(n).cloned().unwrap_or_default(),
                            res_id: res_map.get(n).copied().unwrap_or(0),
                            raw: if raw == u32::MAX { None } else { pool.get(raw as usize).cloned() },
                            data_type: *b.get(a + 15)?,
                            data: u32_at(b, a + 16)?,
                        })
                    })
                    .collect();
                apply_element(&tag, &attrs, &pool, &mut info);
            }
            _ => {}
        }
        pos += size;
    }
    if info.package.is_empty() {
        return Err("No se encontró el nombre del paquete".into());
    }
    Ok(info)
}

fn apply_element(tag: &str, attrs: &[Attr], pool: &[String], info: &mut ApkInfo) {
    match tag {
        "manifest" => {
            for a in attrs {
                if a.name == "package" {
                    info.package = a.as_string(pool).unwrap_or_default();
                } else if a.is("versionCode", ATTR_VERSION_CODE) {
                    info.version_code = a.as_int(pool).unwrap_or(0);
                } else if a.is("versionName", ATTR_VERSION_NAME) {
                    info.version_name = a.as_string(pool).unwrap_or_default();
                }
            }
        }
        "uses-sdk" => {
            for a in attrs {
                if a.is("minSdkVersion", ATTR_MIN_SDK) {
                    info.min_sdk = a.as_int(pool).unwrap_or(1) as i32;
                } else if a.is("targetSdkVersion", ATTR_TARGET_SDK) {
                    info.target_sdk = a.as_int(pool).unwrap_or(0) as i32;
                }
            }
        }
        "uses-permission" | "uses-permission-sdk-23" => {
            if let Some(p) = attrs.iter().find(|a| a.is("name", ATTR_NAME)).and_then(|a| a.as_string(pool)) {
                if !info.permissions.contains(&p) {
                    info.permissions.push(p);
                }
            }
        }
        "application" => {
            if let Some(a) = attrs.iter().find(|a| a.is("label", ATTR_LABEL)) {
                if a.data_type == TYPE_REFERENCE {
                    info.label_res = Some(a.data);
                } else {
                    info.label = a.as_string(pool);
                }
            }
        }
        _ => {}
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// Codificador AXML mínimo, solo para probar el parser.
    pub fn build_axml(elements: &[(&str, Vec<(&str, u32, u8, u32)>)], strings: &[&str]) -> Vec<u8> {
        let idx = |s: &str| strings.iter().position(|x| *x == s).unwrap() as u32;
        // String pool UTF-16
        let mut data = Vec::new();
        let mut offsets = Vec::new();
        for s in strings {
            offsets.push(data.len() as u32);
            let u: Vec<u16> = s.encode_utf16().collect();
            data.extend((u.len() as u16).to_le_bytes());
            for c in u {
                data.extend(c.to_le_bytes());
            }
            data.extend([0, 0]);
        }
        while data.len() % 4 != 0 {
            data.push(0);
        }
        let hdr = 28usize;
        let strings_start = hdr + offsets.len() * 4;
        let mut sp = Vec::new();
        sp.extend(RES_STRING_POOL.to_le_bytes());
        sp.extend((hdr as u16).to_le_bytes());
        sp.extend(((strings_start + data.len()) as u32).to_le_bytes());
        sp.extend((strings.len() as u32).to_le_bytes());
        sp.extend(0u32.to_le_bytes());
        sp.extend(0u32.to_le_bytes()); // flags: UTF-16
        sp.extend((strings_start as u32).to_le_bytes());
        sp.extend(0u32.to_le_bytes());
        for o in offsets {
            sp.extend(o.to_le_bytes());
        }
        sp.extend(data);

        let mut body = sp;
        for (tag, attrs) in elements {
            let mut el = Vec::new();
            el.extend(RES_XML_START_ELEMENT.to_le_bytes());
            el.extend(16u16.to_le_bytes());
            el.extend(((16 + 20 + attrs.len() * 20) as u32).to_le_bytes());
            el.extend(1u32.to_le_bytes());
            el.extend(u32::MAX.to_le_bytes());
            el.extend(u32::MAX.to_le_bytes()); // ns
            el.extend(idx(tag).to_le_bytes());
            el.extend(20u16.to_le_bytes());
            el.extend(20u16.to_le_bytes());
            el.extend((attrs.len() as u16).to_le_bytes());
            el.extend([0u8; 6]);
            for (name, raw, ty, data) in attrs {
                el.extend(u32::MAX.to_le_bytes());
                el.extend(idx(name).to_le_bytes());
                el.extend(raw.to_le_bytes());
                el.extend(8u16.to_le_bytes());
                el.push(0);
                el.push(*ty);
                el.extend(data.to_le_bytes());
            }
            body.extend(el);
        }
        let mut out = Vec::new();
        out.extend(RES_XML.to_le_bytes());
        out.extend(8u16.to_le_bytes());
        out.extend(((8 + body.len()) as u32).to_le_bytes());
        out.extend(body);
        out
    }

    pub fn sample_manifest() -> Vec<u8> {
        let strings = [
            "manifest", "package", "dev.obed.demo", "versionCode", "versionName", "1.4.2",
            "uses-sdk", "minSdkVersion", "targetSdkVersion", "uses-permission", "name",
            "android.permission.INTERNET", "application", "label", "Demo Miau",
        ];
        let s = |x: &str| strings.iter().position(|y| *y == x).unwrap() as u32;
        build_axml(
            &[
                ("manifest", vec![
                    ("package", s("dev.obed.demo"), TYPE_STRING, s("dev.obed.demo")),
                    ("versionCode", u32::MAX, TYPE_INT_DEC, 42),
                    ("versionName", s("1.4.2"), TYPE_STRING, s("1.4.2")),
                ]),
                ("uses-sdk", vec![
                    ("minSdkVersion", u32::MAX, TYPE_INT_DEC, 26),
                    ("targetSdkVersion", u32::MAX, TYPE_INT_DEC, 35),
                ]),
                ("uses-permission", vec![(
                    "name", s("android.permission.INTERNET"), TYPE_STRING, s("android.permission.INTERNET"),
                )]),
                ("application", vec![("label", s("Demo Miau"), TYPE_STRING, s("Demo Miau"))]),
            ],
            &strings,
        )
    }

    #[test]
    fn parses_manifest() {
        let info = parse_manifest(&sample_manifest()).unwrap();
        assert_eq!(info.package, "dev.obed.demo");
        assert_eq!(info.version_code, 42);
        assert_eq!(info.version_name, "1.4.2");
        assert_eq!((info.min_sdk, info.target_sdk), (26, 35));
        assert_eq!(info.permissions, vec!["android.permission.INTERNET"]);
        assert_eq!(info.label.as_deref(), Some("Demo Miau"));
    }

    #[test]
    fn corrupt_manifest_fails_fast() {
        // Mapa de recursos con cabecera mayor que el bloque: antes la resta daba la vuelta y no terminaba nunca.
        let mut b = vec![3, 0, 8, 0, 24, 0, 0, 0];
        b.extend([0x80, 0x01, 0xff, 0x00, 16, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
        assert!(parse_manifest(&b).is_err());
    }

    #[test]
    fn inspects_apk_and_bundle() {
        use std::io::Write;
        let dir = std::env::temp_dir().join(format!("miau_apk_test_{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let opts = zip::write::SimpleFileOptions::default();

        let apk_path = dir.join("demo.apk");
        let mut w = zip::ZipWriter::new(File::create(&apk_path).unwrap());
        w.start_file("AndroidManifest.xml", opts).unwrap();
        w.write_all(&sample_manifest()).unwrap();
        w.finish().unwrap();
        let apk_bytes = std::fs::read(&apk_path).unwrap();
        let info = inspect(&apk_path).unwrap();
        assert_eq!(info.kind, "apk");

        let bundle_path = dir.join("demo.xapk");
        let mut w = zip::ZipWriter::new(File::create(&bundle_path).unwrap());
        for name in ["base.apk", "config.arm64_v8a.apk", "config.es.apk"] {
            w.start_file(name, opts).unwrap();
            w.write_all(&apk_bytes).unwrap();
        }
        w.start_file("manifest.json", opts).unwrap();
        w.write_all(b"{}").unwrap();
        w.finish().unwrap();
        let info = inspect(&bundle_path).unwrap();
        assert_eq!(info.kind, "bundle");
        assert_eq!(info.package, "dev.obed.demo");
        assert_eq!(info.splits.len(), 3);
        let _ = std::fs::remove_dir_all(dir);
    }
}
