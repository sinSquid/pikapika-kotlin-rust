use super::*;
use rusqlite::{Connection, OptionalExtension, params};
use std::{
    sync::{Arc, LazyLock},
    time::{Duration, Instant},
};

fn open(path: &Path) -> Result<Connection> {
    let mut db = Connection::open(path.with_extension("sqlite"))?;
    db.busy_timeout(Duration::from_secs(10))?;
    if db.query_row("PRAGMA user_version", [], |row| row.get::<_, i32>(0))? == 0 {
        let tx = db.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        if tx.query_row("PRAGMA user_version", [], |row| row.get::<_, i32>(0))? == 0 {
            tx.execute_batch(
                "CREATE TABLE ids(local INTEGER PRIMARY KEY, remote TEXT NOT NULL UNIQUE);
                CREATE TABLE chapters(album INTEGER, local INTEGER, remote TEXT NOT NULL,
                    PRIMARY KEY(album,local), UNIQUE(album,remote));
                PRAGMA user_version=1;",
            )?;
            if path.try_exists()? {
                let old: BTreeMap<u64, String> =
                    serde_json::from_reader(io::BufReader::new(fs::File::open(path)?))?;
                for (local, remote) in old {
                    tx.execute("INSERT INTO ids VALUES(?,?)", params![local, remote])?;
                }
            }
        }
        tx.commit()?;
    }
    Ok(db)
}

pub(super) fn record(path: &Path, ids: impl IntoIterator<Item = String>) -> Result<Vec<u64>> {
    let mut db = open(path)?;
    let tx = db.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
    let mut keys = Vec::new();
    for id in ids {
        tx.prepare_cached("INSERT OR IGNORE INTO ids(remote) VALUES(?)")?
            .execute([&id])?;
        keys.push(
            tx.prepare_cached("SELECT local FROM ids WHERE remote=?")?
                .query_row([&id], |r| r.get(0))?,
        );
    }
    tx.commit()?;
    Ok(keys)
}

pub(super) fn resolve(path: &Path, id: u64) -> Result<String> {
    open(path)?
        .query_row("SELECT remote FROM ids WHERE local=?", [id], |r| r.get(0))
        .optional()?
        .ok_or(Failure::Input("找不到作品，请从发现页重新打开"))
}

pub(super) fn folder_ids(
    path: &Path,
    folders: &Folders,
    folder: u64,
) -> Result<std::collections::BTreeSet<String>> {
    let db = open(path)?;
    let mut query = db.prepare("SELECT remote FROM ids WHERE local=?")?;
    let mut ids = std::collections::BTreeSet::new();
    for (&local, &group) in &folders.books {
        if group == folder {
            if let Some(id) = query.query_row([local], |row| row.get(0)).optional()? {
                ids.insert(id);
            }
        }
    }
    Ok(ids)
}

fn stable_ids(path: &Path, album: u64, episodes: &mut [Value], seeds: &Value) -> Result<()> {
    // The API may return descending pages. Sort the complete directory before caching it.
    episodes.sort_by_key(|ep| ep["order"].as_u64());
    let mut db = open(path)?;
    let tx = db.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
    if let Some(saved) = seeds.as_object() {
        for (local, remote) in saved {
            if let (Ok(local), Some(id)) = (
                local.parse::<u64>(),
                remote.as_str().filter(|v| !v.is_empty()),
            ) {
                tx.execute(
                    "INSERT OR IGNORE INTO chapters VALUES(?,?,?)",
                    params![album, local, id],
                )?;
            }
        }
    }
    for ep in episodes {
        let remote = ep["remote_id"]
            .as_str()
            .filter(|v| !v.is_empty())
            .ok_or(Failure::Input("章节标识无效"))?;
        let existing: Option<u64> = tx
            .prepare_cached("SELECT local FROM chapters WHERE album=? AND remote=?")?
            .query_row(params![album, remote], |r| r.get(0))
            .optional()?;
        if let Some(local) = existing {
            ep["id"] = json!(local);
            continue;
        }
        let mut local = item(ep, "order")? + 1;
        if tx
            .prepare_cached("INSERT OR IGNORE INTO chapters VALUES(?,?,?)")?
            .execute(params![album, local, remote])?
            == 0
        {
            // Keep collision IDs outside the entire legacy u32 order range.
            local = tx.query_row(
                "SELECT max(coalesce(max(local),0),4294967296)+1 FROM chapters WHERE album=?",
                [album],
                |row| row.get(0),
            )?;
            tx.execute(
                "INSERT INTO chapters VALUES(?,?,?)",
                params![album, local, remote],
            )?;
        }
        ep["id"] = json!(local);
    }
    tx.commit()?;
    Ok(())
}

type Slot<T> = Arc<Mutex<Option<(Instant, T)>>>;
type Slots<T> = LazyLock<Mutex<BTreeMap<String, Slot<T>>>>;
static DIRECTORIES: Slots<Arc<Vec<Value>>> = LazyLock::new(Default::default);
#[derive(Default)]
struct FavoritePages {
    pages: Vec<(Vec<Comic>, u32, u32)>,
    // Keep only positions. The page cache owns all comic metadata and cover info.
    positions: std::collections::HashMap<String, (usize, usize)>,
}

impl FavoritePages {
    fn push(&mut self, docs: Vec<Comic>, total: u32, last: u32) {
        let page = self.pages.len();
        for (index, comic) in docs.iter().enumerate() {
            self.positions
                .entry(comic.id.clone())
                .or_insert((page, index));
        }
        self.pages.push((docs, total, last));
    }

    fn folder(&self, ids: &std::collections::BTreeSet<String>, page: u32) -> (Vec<Comic>, u32) {
        let mut matches: Vec<_> = ids
            .iter()
            .filter_map(|id| self.positions.get(id).copied())
            .collect();
        matches.sort_unstable();
        let total = matches.len() as u32;
        let docs = matches
            .into_iter()
            .skip(page.saturating_sub(1) as usize * 20)
            .take(20)
            .map(|(p, i)| self.pages[p].0[i].clone())
            .collect();
        (docs, total)
    }
}

static FAVORITES: Slots<FavoritePages> = LazyLock::new(Default::default);

fn slot<T>(slots: &Slots<T>, key: String) -> Result<Slot<T>> {
    let mut map = slots.lock().map_err(|_| Failure::Input("缓存不可用"))?;
    if map.len() >= 128 && !map.contains_key(&key) {
        if let Some(id) = map
            .iter()
            .find(|(_, s)| Arc::strong_count(s) == 1)
            .map(|(k, _)| k.clone())
        {
            map.remove(&id);
        }
    }
    Ok(map.entry(key).or_default().clone())
}
fn scope(path: &Path, r: &Value) -> String {
    json!([path, r["session"]["uid"], r["api"], r["images"], r["proxy"]]).to_string()
}
pub(super) fn directory(
    api: &Api,
    path: &Path,
    r: &Value,
    album: u64,
    id: &str,
) -> Result<Arc<Vec<Value>>> {
    let start = Instant::now();
    let entry = slot(&DIRECTORIES, format!("{}:{album}", scope(path, r)))?;
    let mut cached = entry.lock().map_err(|_| Failure::Input("目录不可用"))?;
    if let Some((at, rows)) = &*cached {
        if at.elapsed() < Duration::from_secs(600) && (r["refresh"] != true || *at >= start) {
            return Ok(rows.clone());
        }
    }
    let mut rows = Vec::new();
    for n in 1.. {
        let list = api.episodes(id, n)?;
        rows.extend(
            list.docs
                .into_iter()
                .map(|ep| json!({"order":ep.order,"title":ep.title,"remote_id":ep.id})),
        );
        if n >= list.pages {
            break;
        }
    }
    stable_ids(path, album, &mut rows, &r["legacy_ids"])?;
    let rows = Arc::new(rows);
    *cached = Some((Instant::now(), rows.clone()));
    Ok(rows)
}

pub(super) fn invalidate_favorites(path: &Path, r: &Value, id: &str, added: bool, uncertain: bool) {
    for newest in [true, false] {
        let key = format!("{}:{newest}", scope(path, r));
        let entry = FAVORITES
            .lock()
            .ok()
            .and_then(|slots| slots.get(&key).cloned());
        let Some(entry) = entry else { continue };
        let Ok(mut cache) = entry.lock() else {
            continue;
        };
        if uncertain || (added && newest) {
            *cache = None;
            continue;
        }
        let Some((_, pages)) = cache.as_mut() else {
            continue;
        };
        // Pages before the changed item keep their ordering. Reload the boundary and tail.
        let tail = pages.pages.len().saturating_sub(1);
        let boundary = pages.positions.get(id).map_or(tail, |&(index, _)| index);
        pages.pages.truncate(boundary);
        pages.positions.retain(|_, (index, _)| *index < boundary);
        for (_, total, _) in &mut pages.pages {
            *total = if added {
                total.saturating_add(1)
            } else {
                total.saturating_sub(1)
            };
        }
    }
}

pub(super) fn favorite_page(
    api: &Api,
    path: &Path,
    r: &Value,
    newest: bool,
    page: u32,
    ids: Option<&std::collections::BTreeSet<String>>,
) -> Result<(Vec<Comic>, u32)> {
    if ids.is_some_and(|ids| ids.is_empty()) {
        return Ok((Vec::new(), 0));
    }
    let entry = slot(&FAVORITES, format!("{}:{newest}", scope(path, r)))?;
    let mut cache = entry.lock().map_err(|_| Failure::Input("收藏缓存不可用"))?;
    if cache
        .as_ref()
        .is_some_and(|(at, _)| at.elapsed() >= Duration::from_secs(300))
        || r["refresh"] == true
    {
        *cache = None;
    }
    let (_, pages) = cache.get_or_insert_with(|| (Instant::now(), FavoritePages::default()));
    if let Some(ids) = ids {
        // Reuse the remote ordering across folder changes. Stop as soon as all IDs are located.
        let mut missing: std::collections::HashSet<_> = ids
            .iter()
            .filter(|id| !pages.positions.contains_key(*id))
            .collect();
        while !missing.is_empty()
            && pages
                .pages
                .last()
                .is_none_or(|(_, _, last)| pages.pages.len() < *last as usize)
        {
            let list = api.favourites(newest, pages.pages.len() as u32 + 1)?;
            for comic in &list.docs {
                missing.remove(&comic.id);
            }
            pages.push(list.docs, list.total, list.pages);
        }
        return Ok(pages.folder(ids, page));
    }
    for n in 1..=page {
        if n as usize > pages.pages.len() {
            let list = api.favourites(newest, n)?;
            pages.push(list.docs, list.total, list.pages);
        }
        let (docs, total, last) = &pages.pages[n as usize - 1];
        if n == page {
            return Ok((docs.clone(), *total));
        }
        if n >= *last {
            return Ok((vec![], *total));
        }
    }
    Err(Failure::Input("无效页码"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn favorite_projection_is_ordered_unique_and_invalidates_the_changed_tail() {
        let path = tempfile::tempdir().unwrap();
        let request = json!({"session":{"uid":9}});
        let key = format!("{}:true", scope(path.path(), &request));
        let entry = slot(&FAVORITES, key).unwrap();
        let mut index = FavoritePages::default();
        for n in 0..3 {
            let docs = (0..20)
                .map(|i| Comic {
                    id: (n * 20 + i).to_string(),
                    title: String::new(),
                    author: None,
                    thumb: None,
                })
                .collect();
            index.push(docs, 60, 3);
        }
        let ids = (0..60).step_by(2).map(|i| i.to_string()).collect();
        let (page, total) = index.folder(&ids, 2);
        assert_eq!((page.len(), total), (10, 30));
        assert_eq!(page[0].id, "40");
        *entry.lock().unwrap() = Some((Instant::now(), index));
        invalidate_favorites(path.path(), &request, "30", false, false);
        let guard = entry.lock().unwrap();
        let kept = &guard.as_ref().unwrap().1;
        assert_eq!(kept.pages.len(), 1);
        assert_eq!(kept.positions.len(), 20);
        assert!(!kept.positions.contains_key("30"));
    }

    #[test]
    fn directory_uses_numeric_order_across_pages_without_changing_ids() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("ids.json");
        for orders in [[1, 2, 3, 10], [10, 3, 2, 1], [3, 10, 1, 2]] {
            let mut rows =
                orders.map(|order| json!({"order":order,"remote_id":format!("ep{order}")}));
            stable_ids(&path, 5, &mut rows, &Value::Null).unwrap();
            assert_eq!(
                rows.map(|row| row["order"].as_u64().unwrap()),
                [1, 2, 3, 10]
            );
        }
    }

    #[test]
    fn migration_keeps_local_ids_and_reopens_without_json() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("ids.json");
        fs::write(&path, br#"{"7":"account:test","11":"book"}"#).unwrap();
        assert_eq!(resolve(&path, 7).unwrap(), "account:test");
        fs::remove_file(&path).unwrap();
        assert_eq!(
            record(&path, ["new".into(), "book".into()]).unwrap(),
            [12, 11]
        );
    }

    #[test]
    fn chapter_mapping_survives_insert_delete_and_reorder() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("ids.json");
        let mut episodes = vec![
            json!({"order":1,"remote_id":"new"}),
            json!({"order":2,"remote_id":"old"}),
        ];
        stable_ids(&path, 5, &mut episodes, &json!({"2":"old"})).unwrap();
        let new_id = episodes[0]["id"].clone();
        assert_ne!(new_id, 2);
        assert_eq!(episodes[1]["id"], 2);
        let mut next = vec![
            json!({"order":1,"remote_id":"old"}),
            json!({"order":2,"remote_id":"other"}),
        ];
        stable_ids(&path, 5, &mut next, &Value::Null).unwrap();
        assert_eq!(next[0]["id"], 2);
        assert_ne!(next[1]["id"], new_id);
        let mut moved = vec![json!({"order":3,"remote_id":"new"})];
        stable_ids(&path, 5, &mut moved, &Value::Null).unwrap();
        assert_eq!(moved[0]["id"], new_id);
    }
}
