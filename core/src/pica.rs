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
    image_origin: Option<String>,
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
        image_origin: r["images"].as_str().map(str::to_owned),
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
fn valid_dimensions(width: u32, height: u32) -> bool {
    width > 0 && height > 0 && u64::from(width) * u64::from(height) <= 64 * 1024 * 1024
}

fn image_info(source: &Path, file: &Path, cached: bool) -> Result<Value> {
    let (width, height) = image::ImageReader::open(source)?
        .with_guessed_format()?
        .into_dimensions()
        .map_err(|_| Failure::Input("图片格式无效"))?;
    if !valid_dimensions(width, height) {
        return Err(Failure::Input("图片尺寸无效"));
    }
    Ok(json!({"path":file,"width":width,"height":height,"cached":cached}))
}

fn cached_image(
    r: &Value,
    file: &Path,
    on_size: &mut dyn FnMut(u32, u32),
) -> Result<Option<Value>> {
    if let Ok(info) = image_info(file, file, true) {
        on_size(
            info["width"].as_u64().unwrap_or_default() as u32,
            info["height"].as_u64().unwrap_or_default() as u32,
        );
        return Ok(Some(info));
    }
    if let Some(delay) = r["cache_only_retry_after"].as_str() {
        return Err(Failure::RateLimited(Some(delay.to_owned())));
    }
    Ok(None)
}

struct SizeProbeWriter<'a> {
    target: &'a mut dyn Write,
    header: Vec<u8>,
    next_probe: usize,
    on_size: &'a mut dyn FnMut(u32, u32),
}

impl Write for SizeProbeWriter<'_> {
    fn write(&mut self, bytes: &[u8]) -> io::Result<usize> {
        let written = self.target.write(bytes)?;
        const LIMIT: usize = 64 * 1024;
        if self.next_probe > LIMIT {
            return Ok(written);
        }
        self.header
            .extend_from_slice(&bytes[..written.min(LIMIT - self.header.len())]);
        if self.header.len() >= self.next_probe {
            let dimensions = image::ImageReader::new(io::Cursor::new(&self.header))
                .with_guessed_format()
                .ok()
                .and_then(|reader| reader.into_dimensions().ok())
                .filter(|&(w, h)| valid_dimensions(w, h));
            if let Some((width, height)) = dimensions {
                (self.on_size)(width, height);
                self.next_probe = usize::MAX;
            } else if self.header.len() == LIMIT {
                self.next_probe = usize::MAX;
            } else {
                // Partial headers are normal. Avoid parsing every small network chunk.
                self.next_probe = (self.header.len() * 2).min(LIMIT);
            }
        }
        Ok(written)
    }

    fn flush(&mut self) -> io::Result<()> {
        self.target.flush()
    }
}

fn routed_media(mut media: Media, request: &Value) -> Media {
    const HOSTS: [&str; 2] = [
        "https://storage1.picacomic.com",
        "https://storage-b.picacomic.com",
    ];
    if let Some(origin) = request["images"].as_str() {
        if HOSTS.contains(&origin) && HOSTS.contains(&media.file_server.trim_end_matches('/')) {
            media.file_server = origin.to_owned();
        }
    }
    media
}

fn save_image(
    api: &Api,
    media: &Media,
    file: &Path,
    offline: bool,
    on_size: Option<&mut dyn FnMut(u32, u32)>,
) -> Result<Value> {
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
        let mut body = response.take(LIMIT + 1);
        let written = if let Some(on_size) = on_size {
            let mut probe = SizeProbeWriter {
                target: &mut writer,
                header: Vec::new(),
                next_probe: 32,
                on_size,
            };
            io::copy(&mut body, &mut probe)?
        } else {
            io::copy(&mut body, &mut writer)?
        };
        if written > LIMIT {
            return Err(Failure::Input("图片过大"));
        }
        writer.flush()?;
    }
    let info = image_info(tmp.path(), file, false)?;
    // Network transfers remain concurrent; bound peak memory during full-image validation.
    let pixels = info["width"].as_u64().unwrap_or(0) * info["height"].as_u64().unwrap_or(0);
    let _validation = crate::reader::resources::ImageBudget::acquire(pixels.saturating_mul(12));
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
fn comment_id(path: &Path, local: u64) -> Result<String> {
    let id = resolve(path, local)?;
    id.strip_prefix("comment:")
        .filter(|value| !value.is_empty())
        .map(str::to_owned)
        .ok_or(Failure::Input("无效评论"))
}

fn comment_page(path: &Path, data: &Value) -> Result<Value> {
    let docs = data["docs"]
        .as_array()
        .ok_or(Failure::Input("评论数据无效"))?;
    let mut keys = Vec::with_capacity(docs.len());
    for row in docs {
        let id = row["_id"]
            .as_str()
            .filter(|id| !id.is_empty())
            .ok_or(Failure::Input("评论标识无效"))?;
        if !row["content"].is_string() {
            return Err(Failure::Input("评论内容无效"));
        }
        keys.push(format!("comment:{id}"));
    }
    let ids = record(path, keys)?;
    let list: Vec<_> = docs
        .iter()
        .zip(ids)
        .map(|(row, id)| {
            let user = &row["_user"];
            json!({
                "CID": id.to_string(), "nickname": user["name"], "content": row["content"],
                "avatar": user["avatar"], "liked": row["isLiked"], "likes": row["likesCount"],
                "children": row["commentsCount"]
            })
        })
        .collect();
    Ok(json!({"list":list,"total":data["total"],"pages":data["pages"]}))
}

fn dispatch(r: &Value, path: &Path, on_size: &mut dyn FnMut(u32, u32)) -> Result<Value> {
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
                        Some(5) => api.filtered_comics("ct", Some(query), sort, page)?,
                        Some(6) => api.filtered_comics("ca", Some(query), sort, page)?,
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
                "chinese_team":detail.chinese_team,"creator":detail.creator,
                "published":detail.created_at,"description":detail.description,"tags":detail.tags,"updated":detail.updated_at.unwrap_or_default()}),
            )
        }
        "favorite_status" => {
            let detail = api.detail(&resolve(path, item(r, "id")?)?)?;
            Ok(json!({"favorite":detail.is_favourite}))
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
            if let Some(info) = cached_image(r, &file, on_size)? {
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
            save_image(&api, &routed_media(media, r), &file, false, None)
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
                if let Some(info) = cached_image(r, &file, on_size)? {
                    return Ok(info);
                }
            } else if let Some(delay) = r["cache_only_retry_after"].as_str() {
                return Err(Failure::RateLimited(Some(delay.to_owned())));
            }
            let media = serde_json::from_value(chapter["media"].clone())?;
            save_image(
                &api,
                &routed_media(media, r),
                &file,
                offline,
                (!offline).then_some(on_size),
            )
        }
        "comments" => {
            let (kind, id) = match r["parent"].as_u64() {
                Some(parent) => ("comment", comment_id(path, parent)?),
                None => ("comic", resolve(path, item(r, "album")?)?),
            };
            let data = api.extra(serde_json::from_value(
                json!({"op":"comments","kind":kind,"id":id,"page":page}),
            )?)?;
            comment_page(path, &data)
        }
        "comment_like" => {
            let id = comment_id(path, item(r, "id")?)?;
            let data = api.extra(Extra::LikeComment { id })?;
            match data["action"].as_str() {
                Some("like") => Ok(json!({"liked":true})),
                Some("unlike") => Ok(json!({"liked":false})),
                _ => Err(Failure::Input("无法确认评论点赞结果")),
            }
        }
        "avatar" => {
            let media: Media = serde_json::from_value(r["media"].clone())?;
            let root = Path::new(r["cache"].as_str().ok_or(Failure::Input("缺少缓存路径"))?);
            let file = root.join(format!("avatars/{:x}.img", md5::compute(&media.path)));
            if let Some(info) = cached_image(r, &file, on_size)? {
                return Ok(info);
            }
            save_image(&api, &routed_media(media, r), &file, false, None)
        }
        "publish_comment" => {
            let (kind, id) = if let Some(reply) = r["reply"].as_u64() {
                ("comment", comment_id(path, reply)?)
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
            let candidate = r[if images { "images" } else { "api" }].as_str();
            let origin = candidate.filter(|raw| {
                reqwest::Url::parse(raw).ok().is_some_and(|url| {
                    url.scheme() == "https"
                        && url.host_str().is_some_and(|name| {
                            name.trim_matches(['[', ']'])
                                .parse::<std::net::IpAddr>()
                                .is_err()
                        })
                })
            });
            let status = api.probe_origin(images, origin)?;
            Ok(json!({"status":status,"milliseconds":start.elapsed().as_millis() as u64}))
        }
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
pub fn respond_with_size(request: &Value, path: &Path, on_size: &mut dyn FnMut(u32, u32)) -> Value {
    match dispatch(request, path, on_size) {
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

    fn respond(request: &Value, path: &Path) -> Value {
        respond_with_size(request, path, &mut |_, _| {})
    }

    #[test]
    fn selected_image_origin_only_rewrites_verified_media_hosts() {
        let media = Media {
            file_server: "https://storage-b.picacomic.com/".into(),
            path: "book/page.jpg".into(),
        };
        let choice = json!({"images":"https://storage1.picacomic.com"});
        let selected = routed_media(media.clone(), &choice);
        assert_eq!(selected.file_server, "https://storage1.picacomic.com");
        assert_eq!(selected.path, media.path);
        assert_eq!(
            routed_media(media.clone(), &json!({"images":"https://127.0.0.1"})).file_server,
            media.file_server
        );
        let other = Media {
            file_server: "https://storage.wikawika.xyz".into(),
            ..media
        };
        assert_eq!(
            routed_media(other.clone(), &choice).file_server,
            other.file_server
        );
    }

    #[test]
    fn comment_ids_round_trip_and_unknown_state_is_not_false() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("ids.json");
        let data = json!({"docs":[{"_id":"main","content":"first","commentsCount":2,"likesCount":1,
            "isLiked":true,"_user":{"name":"sample","avatar":{"path":"a","fileServer":"https://storage1.picacomic.com"}}},
            {"_id":"child","content":"second"}],"total":2,"pages":1});
        let result = comment_page(&path, &data).unwrap();
        let entry = &result["list"][0];
        let cid = entry["CID"].as_str().unwrap().parse().unwrap();
        assert_eq!(comment_id(&path, cid).unwrap(), "main");
        assert_eq!(entry["children"], 2);
        assert_eq!(entry["avatar"]["path"], "a");
        assert_eq!(entry["liked"], true);
        assert!(result["list"][1]["liked"].is_null());
        assert!(comment_page(&path, &json!({"docs":[{"_id":"n"}]})).is_err());
        let book = record(&path, ["book".into()]).unwrap()[0];
        assert!(comment_id(&path, book).is_err());
    }

    #[test]
    fn streaming_page_reports_size_once_before_the_last_chunk() {
        let mut encoded = io::Cursor::new(Vec::new());
        image::RgbImage::new(25, 50)
            .write_to(&mut encoded, image::ImageFormat::Png)
            .unwrap();
        let bytes = encoded.into_inner();
        let mut output = Vec::new();
        let mut events = Vec::new();
        {
            let mut probe = SizeProbeWriter {
                target: &mut output,
                header: Vec::new(),
                next_probe: 32,
                on_size: &mut |w, h| events.push((w, h)),
            };
            probe.write_all(&bytes[..7]).unwrap();
            probe.write_all(&bytes[7..bytes.len() - 1]).unwrap();
            assert_eq!(probe.next_probe, usize::MAX);
            probe.write_all(&bytes[bytes.len() - 1..]).unwrap();
        }
        assert_eq!(events, [(25, 50)]);
        assert_eq!(output, bytes);
    }

    #[test]
    fn invalid_image_probes_only_a_bounded_prefix() {
        let mut sink = io::sink();
        let mut probe = SizeProbeWriter {
            target: &mut sink,
            header: Vec::new(),
            next_probe: 32,
            on_size: &mut |_, _| panic!("invalid image reported dimensions"),
        };
        probe.write_all(&[0; 65_536]).unwrap();
        probe.write_all(&[0; 512]).unwrap();
        assert_eq!(probe.header.len(), 65_536);
        assert!(!valid_dimensions(0, 1));
        assert!(!valid_dimensions(1 << 20, 100));
    }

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
    fn cached_page_reports_dimensions_to_size_listener() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path();
        let index = root.join("ids.json");
        let file = root.join("pica/7/9/original/0.img");
        fs::create_dir_all(file.parent().unwrap()).unwrap();
        image::RgbImage::new(4, 5)
            .save_with_format(&file, image::ImageFormat::Png)
            .unwrap();
        let request = json!({
            "method":"page", "cache":root, "index":0,
            "target":{"album_id":7,"chapter_id":9,"quality":"original"}
        });
        let mut sizes = Vec::new();
        let result = respond_with_size(&request, &index, &mut |width, height| {
            sizes.push((width, height));
        });
        assert_eq!(result["data"]["cached"], true);
        assert_eq!(sizes, vec![(4, 5)]);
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
