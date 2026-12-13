use adblock::{request::Request, Engine, FilterSet};
use jni::{
    objects::{JByteArray, JObject, JString},
    sys::{jboolean, jbyteArray, jint, jstring},
    JNIEnv,
};
use std::{
    collections::HashSet,
    panic::{catch_unwind, AssertUnwindSafe},
    sync::{OnceLock, RwLock},
};

struct Rules {
    ads: Engine,
    tracking: Engine,
    generic: Vec<String>,
}

static ACTIVE: OnceLock<RwLock<Option<Rules>>> = OnceLock::new();
fn active() -> &'static RwLock<Option<Rules>> {
    ACTIVE.get_or_init(Default::default)
}

fn safe_selector(s: &str) -> bool {
    s.len() >= 4
        && s.len() <= 160
        && s.is_ascii()
        && s.contains(['.', '#', '['])
        && s.bytes()
            .all(|c| c.is_ascii_alphanumeric() || b".#-_[]~=^$* '\" >+".contains(&c))
        && s.matches('[').count() <= 3
        && s.matches(' ').count() <= 6
}

pub fn compile(text: &str, cosmetic: bool) -> Option<Vec<u8>> {
    if text.len() > 6_000_000 || !text.starts_with("[Adblock Plus") || !text.ends_with('\n') {
        return None;
    }
    let mut filters = FilterSet::new(false);
    let mut ids = HashSet::new();
    let mut classes = HashSet::new();
    let mut seen = HashSet::new();
    let mut lines = Vec::new();
    for line in text.lines() {
        if line.len() > 2048
            || line.starts_with(['!', '['])
            || line.is_empty()
            || line.contains("##+")
            || line.contains("#$#")
            || line.contains("#%#")
            || line.contains("redirect=")
            || line.contains("redirect-rule=")
            || line.contains("removeparam=")
            || line.contains("$csp")
            || line.contains("$replace")
            || (!cosmetic && line.contains('#'))
            || !seen.insert(line)
        {
            continue;
        }
        if lines.len() >= 195_000 {
            return None;
        }
        lines.push(line);
        if let Some(s) = line.strip_prefix("##") {
            let word = |c: char| c.is_ascii_alphanumeric() || c == '-' || c == '_';
            if let Some(v) = s.strip_prefix('.') {
                classes.insert(v.chars().take_while(|c| word(*c)).collect::<String>());
            }
            if let Some(v) = s.strip_prefix('#') {
                ids.insert(v.chars().take_while(|c| word(*c)).collect::<String>());
            }
        }
    }
    if lines.len() < 30000 {
        return None;
    }
    filters.add_filter_list(lines.join("\n"), Default::default());
    let engine = Engine::new_with_filter_set(filters);
    let mut selectors = engine.hidden_class_id_selectors(classes, ids, &HashSet::new());
    selectors.retain(|s| safe_selector(s));
    selectors.sort_unstable();
    selectors.dedup();
    let names = selectors.join("\n");
    let bytes = engine.serialize();
    if bytes.len() > 24000000 || names.len() > 650000 {
        return None;
    }
    let mut packed = (names.len() as u32).to_le_bytes().to_vec();
    packed.extend(names.as_bytes());
    packed.extend(bytes);
    Some(packed)
}

fn load(data: &[u8]) -> Option<(Engine, Vec<String>)> {
    let n = u32::from_le_bytes(data.get(..4)?.try_into().ok()?) as usize;
    if n > 650000 {
        return None;
    }
    let names = std::str::from_utf8(data.get(4..4 + n)?)
        .ok()?
        .lines()
        .map(str::to_owned)
        .collect();
    let mut e = Engine::default();
    e.deserialize(data.get(4 + n..)?).ok()?;
    Some((e, names))
}

impl Rules {
    fn blocked(&self, url: &str, source: &str, kind: &str, method: &str, mode: i32) -> bool {
        let Ok(req) = Request::new(url, source, kind, method) else {
            return false;
        };
        let mut found = false;
        let mut exempt = false;
        for (bit, engine) in [(1, &self.ads), (2, &self.tracking)] {
            if mode & bit == 0 {
                continue;
            }
            let decision = engine.check_network_request_subset(&req, found, true);
            if decision.important {
                return true;
            }
            exempt |= decision.exception.is_some();
            found |= decision.should_block();
        }
        found && !exempt
    }
    fn cosmetic(&self, url: &str) -> String {
        let page = self.ads.url_cosmetic_resources(url);
        let specific = page
            .hide_selectors
            .iter()
            .filter(|s| safe_selector(s))
            .take(1600);
        let common = self
            .generic
            .iter()
            .filter(|s| !page.generichide && !page.exceptions.contains(*s));
        specific
            .chain(common)
            .map(String::as_str)
            .collect::<Vec<_>>()
            .join("\n")
    }
}

fn guard<T: Default>(f: impl FnOnce() -> Option<T>) -> T {
    catch_unwind(AssertUnwindSafe(f))
        .ok()
        .flatten()
        .unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_app_horizon_one_NativeRules_compile(
    env: JNIEnv,
    _: JObject,
    text: JByteArray,
    ads: jboolean,
) -> jbyteArray {
    guard(|| {
        let data = env.convert_byte_array(text).ok()?;
        let result = compile(std::str::from_utf8(&data).ok()?, ads != 0)?;
        Some(env.byte_array_from_slice(&result).ok()?.into_raw())
    })
}

#[no_mangle]
pub extern "system" fn Java_app_horizon_one_NativeRules_install(
    env: JNIEnv,
    _: JObject,
    a: JByteArray,
    t: JByteArray,
) -> jboolean {
    guard(|| {
        static INIT: std::sync::Once = std::sync::Once::new();
        INIT.call_once(|| std::panic::set_hook(Box::new(|_| {})));
        let (ads, generic) = load(&env.convert_byte_array(a).ok()?)?;
        let (tracking, _) = load(&env.convert_byte_array(t).ok()?)?;
        let rules = Rules {
            ads,
            tracking,
            generic,
        };
        let old = active().write().ok()?.replace(rules);
        drop(old);
        Some(1)
    })
}

#[no_mangle]
pub extern "system" fn Java_app_horizon_one_NativeRules_blocks(
    mut env: JNIEnv,
    _: JObject,
    url: JString,
    site: JString,
    kind: JString,
    method: JString,
    mode: jint,
) -> jboolean {
    guard(|| {
        let mut read = |s: &JString| env.get_string(s).ok().map(String::from);
        let (u, s, k, m) = (read(&url)?, read(&site)?, read(&kind)?, read(&method)?);
        Some(
            active()
                .read()
                .ok()?
                .as_ref()?
                .blocked(&u, &s, &k, &m, mode) as u8,
        )
    })
}

#[no_mangle]
pub extern "system" fn Java_app_horizon_one_NativeRules_selectors(
    mut env: JNIEnv,
    _: JObject,
    url: JString,
) -> jstring {
    guard(|| {
        let u = String::from(env.get_string(&url).ok()?);
        let text = active().read().ok()?.as_ref()?.cosmetic(&u);
        Some(env.new_string(text).ok()?.into_raw())
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn engine(lines: &str) -> Engine {
        let mut set = FilterSet::new(false);
        set.add_filter_list(lines.to_string(), Default::default());
        Engine::new_with_filter_set(set)
    }

    #[test]
    fn context_and_cross_list_exceptions() {
        let rules = Rules {
            ads: engine("||ads.example.org^$script,third-party\n||static.example.org/promo/*$image,domain=news.test"),
            tracking: engine("@@||ads.example.org/login.js$script\n||metrics.example.org^"),
            generic: vec![],
        };
        let hit =
            |url: &str, page: &str, kind: &str, mode| rules.blocked(url, page, kind, "GET", mode);
        let src = "https://news.test/";
        let ad = "https://ads.example.org/banner.js";
        assert!(hit(ad, src, "script", 3));
        assert!(!hit(ad, src, "image", 3));
        assert!(!hit(ad, "https://example.org/", "script", 3));
        assert!(!hit("https://ads.example.org/login.js", src, "script", 3));
        assert!(hit(
            "https://static.example.org/promo/hero.png",
            src,
            "image",
            1
        ));
        assert!(!hit(
            "https://static.example.org/promo/hero.png",
            "https://other.test/",
            "image",
            1
        ));
        assert!(!hit("https://metrics.example.org/", src, "script", 1));
        assert!(hit("https://metrics.example.org/", src, "script", 2));
    }

    #[test]
    fn reject_malformed_input() {
        assert!(compile("bad data", true).is_none());
        assert!(load(&[255, 255, 255, 255]).is_none());
        assert!(load(&[0, 0, 0, 0, 1, 2, 3]).is_none());
        assert!(!safe_selector(".foo{color:red}"));
        assert!(!safe_selector("div:has(script)"));
        assert!(safe_selector("div[id^='ad-slot-']"));
    }
}
