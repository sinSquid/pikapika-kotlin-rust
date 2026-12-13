//! Pika transport behind the original Compose-facing reader protocol.
use pikapika_core::{Api, Comic, Error, Extra, FavouriteAction, Media, Quality, Sort};
use serde_json::{Value, json};
use std::io::{Read, Write};
use std::{collections::BTreeMap, fs, io, path::Path, sync::Mutex};

type Result<T> = std::result::Result<T, Failure>;
#[derive(Debug, thiserror::Error)]
enum Failure {
    #[error(transparent)]
    Database(#[from] rusqlite::Error),
    #[error("图片请求过于频繁")]
    RateLimited(Option<String>),
    #[error(transparent)]
    Api(#[from] Error),
    #[error(transparent)]
    Storage(#[from] io::Error),
    #[error(transparent)]
    Json(#[from] serde_json::Error),
    #[error("{0}")]
    Input(&'static str),
}
mod store;
use store::{record, resolve};
#[derive(PartialEq)]
struct Network {
    proxy: Option<String>,
    api: Option<std::net::IpAddr>,
    images: Option<std::net::IpAddr>,
}
static CLIENT: Mutex<Option<(Network, Api)>> = Mutex::new(None);
static COVERS: Mutex<BTreeMap<String, Media>> = Mutex::new(BTreeMap::new());

fn client(r: &Value) -> Result<Api> {
    fn ip(r: &Value, key: &str) -> Option<std::net::IpAddr> {
        let value = r[key].as_str()?;
        let url = reqwest::Url::parse(value).ok()?;
        url.host_str()?.trim_matches(['[', ']']).parse().ok()
    }
    let network = Network {
        proxy: r["proxy"]
            .as_str()
            .filter(|v| !v.is_empty())
            .map(str::to_owned),
        api: ip(r, "api"),
        images: ip(r, "images"),
    };
    let mut cache = CLIENT.lock().map_err(|_| Failure::Input("网络不可用"))?;
    if let Some((key, client)) = cache.as_ref() {
        if *key == network {
            return Ok(client.clone());
        }
    }
    let api = Api::with_network(network.proxy.as_deref(), network.api, network.images)?;
    *cache = Some((network, api.clone()));
    Ok(api)
}
fn item(request: &Value, key: &str) -> Result<u64> {
    request[key]
        .as_u64()
        .ok_or(Failure::Input("无效作品或章节"))
}
fn image_info(source: &Path, file: &Path) -> Result<Value> {
    let (width, height) = image::ImageReader::open(source)?
        .with_guessed_format()?
        .into_dimensions()
        .map_err(|_| Failure::Input("图片格式无效"))?;
    if width == 0 || height == 0 || u64::from(width) * u64::from(height) > 64 * 1024 * 1024 {
        return Err(Failure::Input("图片尺寸无效"));
    }
    Ok(json!({"path":file,"width":width,"height":height}))
}

fn cached_image(r: &Value, file: &Path) -> Result<Option<Value>> {
    if let Ok(info) = image_info(file, file) {
        return Ok(Some(info));
    }
    if let Some(delay) = r["cache_only_retry_after"].as_str() {
        return Err(Failure::RateLimited(Some(delay.to_owned())));
    }
    Ok(None)
}

fn save_image(api: &Api, media: &Media, file: &Path, offline: bool) -> Result<Value> {
    const LIMIT: u64 = 32 * 1024 * 1024;
    let response = api.image_response(media)?;
    if response.status().as_u16() == 429 {
        let delay = response
            .headers()
            .get("retry-after")
            .and_then(|v| v.to_str().ok())
            .map(str::to_owned);
        return Err(Failure::RateLimited(delay));
    }
    let response = response.error_for_status().map_err(Error::Transport)?;
    if response.content_length().is_some_and(|size| size > LIMIT) {
        return Err(Failure::Input("图片过大"));
    }
    let parent = file.parent().ok_or(Failure::Input("图片路径无效"))?;
    fs::create_dir_all(parent)?;
    let mut tmp = tempfile::NamedTempFile::new_in(parent)?;
    {
        let mut writer = io::BufWriter::with_capacity(64 * 1024, tmp.as_file_mut());
        if io::copy(&mut response.take(LIMIT + 1), &mut writer)? > LIMIT {
            return Err(Failure::Input("图片过大"));
        }
        writer.flush()?;
    }
    let info = image_info(tmp.path(), file)?;
    // Network transfers remain concurrent; bound peak memory during full-image validation.
    static VALIDATION: Mutex<()> = Mutex::new(());
    let _validation = VALIDATION
        .lock()
        .map_err(|_| Failure::Input("图片校验不可用"))?;
    let mut reader = image::ImageReader::open(tmp.path())?.with_guessed_format()?;
    let mut limits = image::Limits::default();
    limits.max_alloc = Some(128 * 1024 * 1024);
    reader.limits(limits);
    reader
        .decode()
        .map_err(|_| Failure::Input("图片数据不完整或尺寸过大"))?;
    drop(_validation);
    if offline {
        tmp.as_file().sync_all()?;
    }
    tmp.persist(file).map_err(|e| e.error)?;
    Ok(info)
}
fn catalog(path: &Path, comics: Vec<Comic>, total: u32) -> Result<Value> {
    let ids = record(path, comics.iter().map(|c| c.id.clone()))?;
    {
        let mut cache = COVERS
            .lock()
            .map_err(|_| Failure::Input("封面缓存不可用"))?;
        if cache.len() > 2048 {
            cache.clear();
        }
        for c in &comics {
            if let Some(media) = &c.thumb {
                cache.insert(c.id.clone(), media.clone());
            }
        }
    }
    let items: Vec<_> = comics
        .into_iter()
        .zip(ids)
        .map(|(c, id)| json!({"id":id,"title":c.title,"author":c.author.unwrap_or_default()}))
        .collect();
    Ok(json!({"items":items,"total":total,"folders":[]}))
}
#[derive(Default, serde::Serialize, serde::Deserialize)]
struct Folders {
    names: BTreeMap<u64, String>,
    books: BTreeMap<u64, u64>,
    next: u64,
}
static FOLDER_LOCK: Mutex<()> = Mutex::new(());
fn read_folders(path: &Path, request: &Value) -> Result<(std::path::PathBuf, Folders)> {
    let account = request["session"]["uid"]
        .as_u64()
        .ok_or(Failure::Input("请先登录"))?;
    let file = path.with_extension(format!("{account}.folders"));
    let folders = match fs::read(&file) {
        Ok(data) => serde_json::from_slice(&data)?,
        Err(e) if e.kind() == io::ErrorKind::NotFound => Folders::default(),
        Err(e) => return Err(e.into()),
    };
    Ok((file, folders))
}
fn manage_folder(path: &Path, r: &Value) -> Result<Value> {
    let _guard = FOLDER_LOCK
        .lock()
        .map_err(|_| Failure::Input("收藏夹不可用"))?;
    let (file, mut folders) = read_folders(path, r)?;
    let m = &r["mutation"];
    let folder = m["folder"].as_u64().unwrap_or(0);
    let name = m["name"].as_str().map(str::trim).filter(|v| !v.is_empty());
    match m["operation"].as_str() {
        Some("add") => {
            folders.next += 1;
            let id = folders.next;
            folders.names.insert(
                id,
                name.ok_or(Failure::Input("请输入收藏夹名称"))?.to_owned(),
            );
        }
        Some("rename") => {
            *folders
                .names
                .get_mut(&folder)
                .ok_or(Failure::Input("收藏夹不存在"))? =
                name.ok_or(Failure::Input("请输入收藏夹名称"))?.to_owned();
        }
        Some("delete") => {
            folders.names.remove(&folder);
            folders.books.retain(|_, id| *id != folder);
        }
        Some("move") => {
            let book = item(m, "album")?;
            if folder == 0 {
                folders.books.remove(&book);
            } else if folders.names.contains_key(&folder) {
                folders.books.insert(book, folder);
            } else {
                return Err(Failure::Input("收藏夹不存在"));
            }
        }
        _ => return Err(Failure::Input("无效收藏夹操作")),
    }
    let tmp = file.with_extension("folders-tmp");
    fs::write(&tmp, serde_json::to_vec(&folders)?)?;
    fs::rename(&tmp, &file)?;
    Ok(json!({"success":true}))
}
fn favourites(api: &Api, path: &Path, r: &Value, folder: u64, page: u32) -> Result<Value> {
    if r["session"]["pica_token"].as_str().is_none() {
        return Err(Failure::Api(Error::Service {
            status: reqwest::StatusCode::UNAUTHORIZED,
            code: Some(401),
            service: None,
        }));
    }
    let (_, folders) = read_folders(path, r)?;
    let newest_first = r["order"].as_str() != Some("da");
    let ids = if folder == 0 {
        None
    } else {
        Some(store::folder_ids(path, &folders, folder)?)
    };
    let (docs, total) = store::favorite_page(api, path, r, newest_first, page, ids.as_ref())?;
    let mut data = catalog(path, docs, total)?;
    data["folders"] = Value::Array(
        folders
            .names
            .into_iter()
            .map(|(id, name)| json!({"id":id,"name":name}))
            .collect(),
    );
    Ok(data)
}
fn dispatch(r: &Value, path: &Path) -> Result<Value> {
    let method = r["method"].as_str().unwrap_or_default();
    let mut api = client(r)?;
    if let Some(ms) = r["budget_ms"].as_u64() {
        api.set_budget(ms);
    }
    if let Some(token) = r["session"]["pica_token"].as_str() {
        api.restore_session(token)?;
    }
    let page = r["page"]
        .as_u64()
        .and_then(|v| u32::try_from(v).ok())
        .unwrap_or(1);
    match method {
        "pica_extra" => {
            let mut action = r["request"].clone();
            if matches!(
                action["op"].as_str(),
                Some("recommendations" | "like_comic")
            ) {
                let id = resolve(path, item(&action, "id")?)?;
                action["id"] = Value::String(id);
            }
            let op = serde_json::from_value(action.clone())?;
            let data = api.extra(op)?;
            let value = match action["op"].as_str() {
                Some("random") | Some("recommendations") => {
                    let books: Vec<Comic> = serde_json::from_value(data)?;
                    let total = books.len() as u32;
                    catalog(path, books, total)?["items"].clone()
                }
                Some("collections") => {
                    let mut groups = Vec::new();
                    for group in data.as_array().ok_or(Failure::Input("合集数据无效"))? {
                        let books: Vec<Comic> = serde_json::from_value(group["comics"].clone())?;
                        let total = books.len() as u32;
                        groups.push(json!({"title":group["title"],"items":catalog(path,books,total)?["items"]}));
                    }
                    Value::Array(groups)
                }
                _ => data,
            };
            Ok(json!({"value":value}))
        }
        "login" => {
            let token = api.login(
                r["username"].as_str().unwrap_or_default(),
                r["password"].as_str().unwrap_or_default(),
            )?;
            let profile = api.profile()?;
            let uid = record(path, [format!("account:{}", profile.id)])?[0];
            Ok(
                json!({"uid":uid,"username":profile.name,"pica_token":token,"origin":"https://picaapi.picacomic.com"}),
            )
        }
        "validate_session" => {
            api.profile()?;
            Ok(json!({"valid":true}))
        }
        "catalog_directory" => {
            let mut categories = vec![json!({"slug":"","name":"全部"})];
            categories.extend(
                api.categories()?
                    .into_iter()
                    .filter(|c| !c.is_web)
                    .map(|c| json!({"slug":c.title,"name":c.title})),
            );
            Ok(json!({"categories":categories,"blocks":[]}))
        }
        "weekly_options" => Ok(
            json!({"categories":[{"id":"H24","time":"日榜"},{"id":"D7","time":"周榜"},{"id":"D30","time":"月榜"}],"type":[{"id":"VC","title":"浏览排行"}]}),
        ),
        "manage_folder" => manage_folder(path, r),
        "catalog" => {
            let f = &r["filter"];
            let sort = match r["order"].as_str() {
                Some("dd" | "mr") => Sort::Newest,
                Some("da") => Sort::Oldest,
                Some("ld" | "tf") => Sort::MostLiked,
                Some("vd" | "mv") => Sort::MostViewed,
                _ => Sort::Default,
            };
            let results = match f["kind"].as_str() {
                Some("browse") => api.comics(f["category"].as_str(), sort, page)?,
                Some("search") => {
                    let query = f["query"].as_str().unwrap_or_default();
                    match f["field"].as_i64() {
                        Some(2) => api.filtered_comics("a", Some(query), sort, page)?,
                        Some(3) => api.filtered_comics("t", Some(query), sort, page)?,
                        _ => api.search(query, &[], sort, page)?,
                    }
                }
                Some("weekly") => {
                    if page > 1 {
                        return catalog(path, Vec::new(), 0);
                    }
                    let period = f["category"]
                        .as_str()
                        .filter(|v| matches!(*v, "H24" | "D7" | "D30"))
                        .unwrap_or("D7");
                    let data = api.extra(Extra::Ranking {
                        period: period.to_owned(),
                    })?;
                    let comics: Vec<Comic> = serde_json::from_value(data)?;
                    let total = comics.len() as u32;
                    return catalog(path, comics, total);
                }
                Some("favorites") => {
                    return favourites(&api, path, r, f["folder"].as_u64().unwrap_or(0), page);
                }
                _ => return Ok(json!({"items":[],"total":0,"folders":[]})),
            };
            catalog(path, results.docs, results.total)
        }
        "like_status" => {
            let id = resolve(path, item(r, "id")?)?;
            let detail = api.detail(&id)?;
            Ok(json!({"liked":detail.is_liked,"likes_count":detail.likes_count}))
        }
        "album" => {
            let key = item(r, "id")?;
            let id = resolve(path, key)?;
            let detail = api.detail(&id)?;
            let directory = store::directory(&api, path, r, key, &id)?;
            let chapters = directory.as_ref();
            Ok(
                json!({"id":key,"title":detail.comic.title,"chapters":chapters,"favorite":detail.is_favourite,"liked":detail.is_liked,"likes_count":detail.likes_count,
                "authors":detail.comic.author.into_iter().collect::<Vec<_>>(),"total_views":detail.views_count,"total_photos":detail.pages_count,"comment_total":detail.comments_count,
                "published":detail.created_at,"description":detail.description,"tags":detail.tags,"updated":detail.updated_at.unwrap_or_default()}),
            )
        }
        "toggle_favorite" => {
            let id = resolve(path, item(r, "id")?)?;
            let action = api.toggle_favourite(&id);
            store::invalidate_favorites(
                path,
                r,
                &id,
                matches!(&action, Ok(FavouriteAction::Added)),
                action.is_err(),
            );
            Ok(json!({"favorite":action?==FavouriteAction::Added}))
        }
        "cover" => {
            let key = item(r, "id")?;
            let file = Path::new(r["cache"].as_str().ok_or(Failure::Input("缺少缓存路径"))?)
                .join(format!("albums/{key}_3x4.jpg"));
            if let Some(info) = cached_image(r, &file)? {
                return Ok(info);
            }
            let id = resolve(path, key)?;
            let cached = COVERS
                .lock()
                .map_err(|_| Failure::Input("封面缓存不可用"))?
                .get(&id)
                .cloned();
            let media = if let Some(media) = cached {
                media
            } else {
                api.detail(&id)?
                    .comic
                    .thumb
                    .ok_or(Failure::Input("暂无封面"))?
            };
            save_image(&api, &media, &file, false)
        }
        "chapter" => {
            let album = item(r, "album")?;
            let chapter = item(r, "chapter")?;
            let id = resolve(path, album)?;
            let directory = store::directory(&api, path, r, album, &id)?;
            let ep = directory
                .iter()
                .find(|ep| ep["id"] == chapter)
                .ok_or(Failure::Input("章节已不存在"))?;
            let order =
                u32::try_from(item(ep, "order")?).map_err(|_| Failure::Input("无效章序"))?;
            let remote_id = &ep["remote_id"];
            let quality = match r["quality"].as_str() {
                Some("high") => Quality::High,
                Some("medium") => Quality::Medium,
                Some("low") => Quality::Low,
                _ => Quality::Original,
            };
            let mut pages = Vec::new();
            let mut n = 1;
            loop {
                let result = api.pictures(&id, order, quality, n)?;
                pages.extend(result.docs.into_iter().map(|p| p.media));
                if n >= result.pages {
                    break;
                }
                n += 1;
            }
            if pages.is_empty() {
                return Err(Failure::Input("章节没有可用图片"));
            }
            Ok(
                json!({"album_id":album,"chapter_id":chapter,"title":format!("第 {order} 章"),"remote_id":remote_id,"quality":quality_name(quality),"pages":pages}),
            )
        }
        "page" => {
            let chapter = &r["target"];
            let album = item(chapter, "album_id")?;
            let chapter_id = item(chapter, "chapter_id")?;
            let idx = usize::try_from(item(r, "index")?).map_err(|_| Failure::Input("无效页码"))?;
            let root = Path::new(r["cache"].as_str().ok_or(Failure::Input("缺少缓存路径"))?);
            let quality = chapter["quality"]
                .as_str()
                .filter(|v| matches!(*v, "low" | "medium" | "high"))
                .unwrap_or("original");
            let name = match chapter["media"]["path"].as_str() {
                Some(media) => format!("{idx}-{:x}.img", md5::compute(media)),
                None => format!("{idx}.img"),
            };
            let offline = r["offline"].as_bool() == Some(true);
            let file = if offline {
                root.join(format!("{album}/{chapter_id}/{quality}/{name}"))
            } else {
                root.join(format!("pica/{album}/{chapter_id}/{quality}/{name}"))
            };
            if r["refresh"] != true {
                if let Some(info) = cached_image(r, &file)? {
                    return Ok(info);
                }
            } else if let Some(delay) = r["cache_only_retry_after"].as_str() {
                return Err(Failure::RateLimited(Some(delay.to_owned())));
            }
            let media = serde_json::from_value(chapter["media"].clone())?;
            save_image(&api, &media, &file, offline)
        }
        "comments" => {
            let id = resolve(path, item(r, "album")?)?;
            let data = api.extra(serde_json::from_value(
                json!({"op":"comments","kind":"comic","id":id,"page":page}),
            )?)?;
            let docs = data["docs"]
                .as_array()
                .ok_or(Failure::Input("评论数据无效"))?;
            let ids = record(
                path,
                docs.iter()
                    .filter_map(|v| v["_id"].as_str().map(|s| format!("comment:{s}"))),
            )?;
            let list: Vec<_> = docs
                .iter()
                .filter(|v| v["_id"].is_string())
                .zip(ids)
                .map(|(v, n)| {
                    json!({
                      "CID":n.to_string(),"nickname":v["_user"]["name"],"content":v["content"]
                    })
                })
                .collect();
            Ok(json!({"list":list,"total":data["total"]}))
        }
        "publish_comment" => {
            let (kind, id) = if let Some(reply) = r["reply"].as_u64() {
                let id = resolve(path, reply)?;
                (
                    "comment",
                    id.strip_prefix("comment:")
                        .ok_or(Failure::Input("无效评论"))?
                        .to_owned(),
                )
            } else {
                ("comic", resolve(path, item(r, "album")?)?)
            };
            api.extra(serde_json::from_value(
                json!({"op":"post","kind":kind,"id":id,"content":r["text"]}),
            )?)?;
            Ok(json!({"success":true}))
        }
        "probe_route" => {
            let start = std::time::Instant::now();
            let images = r["kind"].as_str() == Some("images");
            let status = api.probe_network(images)?;
            Ok(json!({"status":status,"milliseconds":start.elapsed().as_millis() as u64}))
        }
        "refresh_routes" => Ok(json!({"api":["https://picaapi.picacomic.com"],"images":[]})),
        "daily_check_in_status" => {
            let user = api.extra(Extra::Account)?;
            Ok(json!({"signed":user["isPunched"].as_bool().unwrap_or(false)}))
        }
        "check_in" => {
            api.extra(Extra::Punch)?;
            Ok(json!({"message":"签到成功"}))
        }
        _ => Err(Failure::Input("此入口尚未接入 Pika")),
    }
}

fn quality_name(quality: Quality) -> &'static str {
    match quality {
        Quality::High => "high",
        Quality::Medium => "medium",
        Quality::Low => "low",
        Quality::Original => "original",
    }
}
pub fn respond(request: &Value, path: &Path) -> Value {
    match dispatch(request, path) {
        Ok(data) => json!({"data":data}),
        Err(Failure::RateLimited(delay)) => json!({
            "error":"图片请求过于频繁",
            "api_failure":{"kind":"http","code":429,"retry_after":delay}
        }),
        Err(e) => {
            let (kind, code) = match &e {
                Failure::Api(Error::Service { status, code, .. })
                    if status.as_u16() == 401 || *code == Some(401) =>
                {
                    ("authentication", Some(401))
                }
                Failure::Api(Error::Service { status, code, .. }) => {
                    ("service", code.or(Some(status.as_u16().into())))
                }
                Failure::Api(Error::Deadline) => ("timeout", None),
                Failure::Api(Error::Transport(e)) if e.is_timeout() => ("timeout", None),
                Failure::Api(Error::Transport(_)) => ("network", None),
                _ => ("response", None),
            };
            json!({"error":e.to_string(),"api_failure":{"kind":kind,"code":code}})
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn single_page_cache_respects_quality_offline_and_cooldown() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path();
        let index = root.join("ids.json");
        let file = root.join("pica/7/9/high/0.img");
        fs::create_dir_all(file.parent().unwrap()).unwrap();
        image::RgbImage::new(2, 3)
            .save_with_format(&file, image::ImageFormat::Png)
            .unwrap();
        let mut request = json!({
            "method":"page", "cache":root, "index":0, "cache_only_retry_after":"17",
            "target":{"album_id":7,"chapter_id":9,"quality":"high"}
        });
        assert_eq!(respond(&request, &index)["data"]["height"], 3);
        request["target"]["quality"] = json!("low");
        assert_eq!(respond(&request, &index)["api_failure"]["code"], 429);
        request["target"]["quality"] = json!("high");
        request["offline"] = json!(true);
        assert_eq!(
            respond(&request, &index)["api_failure"]["retry_after"],
            "17"
        );
        let offline = root.join("7/9/high/0.img");
        fs::create_dir_all(offline.parent().unwrap()).unwrap();
        fs::copy(file, &offline).unwrap();
        assert_eq!(respond(&request, &index)["data"]["path"], json!(offline));
    }

    #[test]
    fn catalog_keeps_stable_local_ids_and_account_folders_round_trip() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("ids.json");
        assert_eq!(
            record(&path, ["alpha".into(), "beta".into()]).unwrap(),
            [1, 2]
        );
        assert_eq!(
            record(&path, ["beta".into(), "gamma".into()]).unwrap(),
            [2, 3]
        );
        assert_eq!(resolve(&path, 1).unwrap(), "alpha");
        let r = json!({"session":{"uid":5},"mutation":{"operation":"add","name":"later"}});
        assert!(manage_folder(&path, &r).is_ok());
        let r = json!({"session":{"uid":5},"mutation":{"operation":"move","album":2,"folder":1}});
        assert!(manage_folder(&path, &r).is_ok());
        let (_, folders) = read_folders(&path, &r).unwrap();
        assert_eq!(folders.books.get(&2), Some(&1));
        assert!(
            read_folders(&path, &json!({"session":{"uid":6}}))
                .unwrap()
                .1
                .names
                .is_empty()
        );
        let result = respond(&json!({"method":"unknown"}), &path);
        assert_eq!(result["api_failure"]["kind"], "response");
    }
}
