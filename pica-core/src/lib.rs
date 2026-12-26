mod extra;
pub use extra::Extra;
mod model;
mod sign;
pub use model::*;
use reqwest::{blocking::Client, header::HeaderValue, Method, StatusCode, Url};
use serde::{de::DeserializeOwned, Deserialize};
use serde_json::{json, Value};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

#[derive(Debug, thiserror::Error)]
pub enum Error {
    #[error("request deadline exceeded")]
    Deadline,
    #[error("secure randomness unavailable for request nonce")]
    RandomSource,
    #[error("transport error: {0}")]
    Transport(#[from] reqwest::Error),
    #[error("HTTP {status}, API code {code:?}, service error {service:?}")]
    Service {
        status: StatusCode,
        code: Option<u32>,
        service: Option<String>,
    },
    #[error("invalid API response: {0}")]
    Decode(#[from] serde_json::Error),
    #[error("missing or invalid {0}")]
    Invalid(&'static str),
}
pub type Result<T> = std::result::Result<T, Error>;
#[derive(Clone)]
pub struct Api {
    #[cfg(test)]
    test_origin: Option<Url>,
    client: Client,
    images: Client,
    token: HeaderValue,
    deadline: Option<std::time::Instant>,
}
#[derive(Deserialize)]
struct Envelope {
    code: u32,
    data: Option<Value>,
}

impl Api {
    pub fn new() -> Result<Self> {
        Self::with_network(None, None, None)
    }
    pub fn with_network(
        proxy: Option<&str>,
        api_ip: Option<std::net::IpAddr>,
        image_ip: Option<std::net::IpAddr>,
    ) -> Result<Self> {
        let proxy = proxy.map(reqwest::Proxy::all).transpose()?;
        let base = || {
            let builder = Client::builder()
                .https_only(true)
                .timeout(Duration::from_secs(30));
            match &proxy {
                Some(p) => builder.proxy(p.clone()),
                None => builder,
            }
        };
        let mut api = base();
        if let Some(ip) = api_ip {
            api = api.resolve("picaapi.picacomic.com", std::net::SocketAddr::new(ip, 443))
        }
        let mut images = base();
        if let Some(ip) = image_ip {
            for host in [
                "storage1.picacomic.com",
                "s2.picacomic.com",
                "s3.picacomic.com",
                "storage-b.picacomic.com",
                "storage.wikawika.xyz",
            ] {
                images = images.resolve(host, std::net::SocketAddr::new(ip, 443))
            }
        }
        Ok(Self {
            #[cfg(test)]
            test_origin: None,
            client: api
                .redirect(reqwest::redirect::Policy::none())
                .retry(reqwest::retry::never())
                .build()?,
            images: images.build()?,
            deadline: None,
            token: HeaderValue::from_static(""),
        })
    }
    pub fn set_budget(&mut self, milliseconds: u64) {
        self.deadline = Some(std::time::Instant::now() + Duration::from_millis(milliseconds.clamp(1, 30_000)));
    }

    pub fn restore_session(&mut self, token: &str) -> Result<()> {
        if token.trim().is_empty() {
            return Err(Error::Invalid("token"));
        }
        let mut h = HeaderValue::from_str(token).map_err(|_| Error::Invalid("token"))?;
        h.set_sensitive(true);
        self.token = h;
        Ok(())
    }
    pub fn clear_session(&mut self) {
        self.token = HeaderValue::from_static("");
    }
    fn request<T: DeserializeOwned>(
        &self,
        method: Method,
        url: Url,
        body: Option<Value>,
        quality: Quality,
        field: &'static str,
    ) -> Result<T> {
        let now = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map_err(|_| Error::Invalid("system clock"))?
            .as_secs();
        let uri = url
            .as_str()
            .strip_prefix("https://picaapi.picacomic.com/")
            .ok_or(Error::Invalid("API URL"))?;
        let nonce = sign::new_nonce()?;
        let sig = sign::signature(uri, now, &nonce, method.as_str());
        #[cfg(test)]
        let url = match &self.test_origin {
            Some(origin) => origin.join(uri).expect("test request URL"),
            None => url,
        };
        let mut req = self
            .client
            .request(method, url)
            .header("api-key", sign::API_KEY)
            .header("nonce", nonce)
            .header("signature", sig)
            .header("time", now.to_string())
            .header("accept", "application/vnd.picacomic.com.v1+json")
            .header("app-channel", "2")
            .header("app-version", "2.2.1.2.3.3")
            .header("app-uuid", "defaultUuid")
            .header("app-platform", "android")
            .header("app-build-version", "44")
            .header("content-type", "application/json; charset=UTF-8")
            .header("user-agent", "okhttp/3.8.1")
            .header("authorization", self.token.clone())
            .header("image-quality", quality.code());
        if let Some(v) = body {
            req = req.body(v.to_string());
        }
        if let Some(deadline) = self.deadline {
            let remaining = deadline.saturating_duration_since(std::time::Instant::now());
            if remaining.is_zero() {
                return Err(Error::Deadline);
            }
            req = req.timeout(remaining);
        }
        let rsp = req.send()?;
        let status = rsp.status();
        let bytes = rsp.bytes()?;
        decode(status, &bytes, field)
    }
    fn get<T: DeserializeOwned>(&self, url: Url, field: &'static str) -> Result<T> {
        self.request(Method::GET, url, None, Quality::Original, field)
    }
    pub fn login(&mut self, account: &str, password: &str) -> Result<String> {
        let token: String = self.request(
            Method::POST,
            route(&["auth", "sign-in"])?,
            Some(json!({"email":account,"password":password})),
            Quality::Original,
            "token",
        )?;
        self.restore_session(&token)?;
        Ok(token)
    }
    pub fn profile(&self) -> Result<Profile> {
        self.get(route(&["users", "profile"])?, "user")
    }
    pub fn categories(&self) -> Result<Vec<Category>> {
        self.get(route(&["categories"])?, "categories")
    }
    pub fn comics(&self, category: Option<&str>, sort: Sort, page: u32) -> Result<Page<Comic>> {
        self.filtered_comics("c", category, sort, page)
    }
    pub fn filtered_comics(
        &self,
        field: &str,
        category: Option<&str>,
        sort: Sort,
        page: u32,
    ) -> Result<Page<Comic>> {
        if !matches!(field, "c" | "t" | "a" | "ca" | "ct") {
            return Err(Error::Invalid("comic filter"));
        }
        let mut url = route(&["comics"])?;
        if let Some(c) = category.filter(|c| !c.is_empty()) {
            url.query_pairs_mut().append_pair(field, c);
        }
        url.query_pairs_mut().append_pair("s", sort.code());
        self.get(paged(url, page)?, "comics")
    }
    pub fn search(
        &self,
        keyword: &str,
        categories: &[String],
        sort: Sort,
        page: u32,
    ) -> Result<Page<Comic>> {
        let mut body = json!({"keyword":keyword,"sort":sort.code()});
        if !categories.is_empty() {
            body["categories"] = json!(categories);
        }
        self.request(
            Method::POST,
            paged(route(&["comics", "advanced-search"])?, page)?,
            Some(body),
            Quality::Original,
            "comics",
        )
    }
    pub fn detail(&self, id: &str) -> Result<Detail> {
        self.get(route(&["comics", id])?, "comic")
    }
    pub fn episodes(&self, id: &str, page: u32) -> Result<Page<Episode>> {
        self.get(paged(route(&["comics", id, "eps"])?, page)?, "eps")
    }
    pub fn pictures(
        &self,
        id: &str,
        order: u32,
        quality: Quality,
        page: u32,
    ) -> Result<Page<Picture>> {
        let url = paged(
            route(&["comics", id, "order", &order.to_string(), "pages"])?,
            page,
        )?;
        self.request(Method::GET, url, None, quality, "pages")
    }
    pub fn favourites(&self, newest_first: bool, page: u32) -> Result<Page<Comic>> {
        let mut url = route(&["users", "favourite"])?;
        url.query_pairs_mut()
            .append_pair("s", if newest_first { "dd" } else { "da" });
        self.get(paged(url, page)?, "comics")
    }
    /// Toggles once. If the outcome is unknown, read detail before issuing another write.
    pub fn toggle_favourite(&self, id: &str) -> Result<FavouriteAction> {
        self.request(
            Method::POST,
            route(&["comics", id, "favourite"])?,
            None,
            Quality::Original,
            "action",
        )
    }
    pub fn probe_network(&self, images: bool) -> Result<u16> {
        self.probe_origin(images, None)
    }

    pub fn probe_origin(&self, images: bool, origin: Option<&str>) -> Result<u16> {
        let response = if images {
            self.images.head(origin.unwrap_or("https://storage1.picacomic.com/")).send()?
        } else {
            self.client
                .get(format!("{}/categories", origin.unwrap_or("https://picaapi.picacomic.com").trim_end_matches('/')))
                .header("accept", "application/vnd.picacomic.com.v1+json")
                .send()?
        };
        Ok(response.status().as_u16())
    }

    pub fn image(&self, media: &Media) -> Result<Vec<u8>> {
        Ok(self.image_response(media)?.error_for_status()?.bytes()?.to_vec())
    }

    pub fn image_response(&self, media: &Media) -> Result<reqwest::blocking::Response> {
        let url = Url::parse(&format!(
            "{}/static/{}",
            media.file_server.trim_end_matches('/'),
            media.path.trim_start_matches('/')
        ))
        .map_err(|_| Error::Invalid("image URL"))?;
        Ok(self.images.get(url).send()?)
    }
}
fn route(segments: &[&str]) -> Result<Url> {
    if segments.iter().any(|s| matches!(*s, "" | "." | "..")) {
        return Err(Error::Invalid("path segment"));
    }
    let mut url = Url::parse("https://picaapi.picacomic.com/").expect("valid API origin");
    url.path_segments_mut()
        .expect("hierarchical URL")
        .extend(segments);
    Ok(url)
}
fn paged(mut url: Url, page: u32) -> Result<Url> {
    if page == 0 {
        return Err(Error::Invalid("page number"));
    }
    url.query_pairs_mut().append_pair("page", &page.to_string());
    Ok(url)
}
fn decode<T: DeserializeOwned>(status: StatusCode, bytes: &[u8], field: &'static str) -> Result<T> {
    let parsed = serde_json::from_slice::<Envelope>(bytes);
    if !status.is_success() || parsed.as_ref().is_ok_and(|e| e.code != 200) {
        let v: Value = serde_json::from_slice(bytes).unwrap_or(Value::Null);
        return Err(Error::Service {
            status,
            code: parsed.ok().map(|e| e.code),
            service: v["error"].as_str().map(str::to_owned),
        });
    }
    let data = parsed?.data;
    if field.is_empty() {
        return Ok(serde_json::from_value(data.unwrap_or(Value::Null))?);
    }
    let mut data = data.ok_or(Error::Invalid("data"))?;
    let value = data.get_mut(field).ok_or(Error::Invalid(field))?.take();
    Ok(serde_json::from_value(value)?)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn wire_pages_and_favourite_results() {
        let page: Page<Comic>=decode(StatusCode::OK,br#"{"code":200,"data":{"comics":{"docs":[],"page":"1","pages":0,"total":0,"limit":"20"}}}"#,"comics").unwrap();
        assert_eq!((page.page, page.limit), (1, 20));
        let action: FavouriteAction = decode(
            StatusCode::OK,
            br#"{"code":200,"data":{"action":"un_favourite"}}"#,
            "action",
        )
        .unwrap();
        assert_eq!(action, FavouriteAction::Removed);
    }
    #[test]
    fn handles_non_json_http_errors_and_rejected_envelopes() {
        assert!(matches!(
            decode::<Value>(StatusCode::BAD_GATEWAY, b"gateway", "x"),
            Err(Error::Service {
                status: StatusCode::BAD_GATEWAY,
                ..
            })
        ));
        assert!(matches!(
            decode::<Value>(StatusCode::OK, br#"{"code":401,"error":"1002"}"#, "x"),
            Err(Error::Service {
                code: Some(401),
                ..
            })
        ));
        assert!(matches!(
            decode::<Value>(StatusCode::OK, br#"{"code":200,"data":{}}"#, "comic"),
            Err(Error::Invalid("comic"))
        ));
    }
    #[test]
    fn list_and_ranking_use_distinct_query_parameters() {
        use std::{
            io::{BufRead, BufReader, Write},
            net::TcpListener,
        };
        let cases = [
            ("GET /comics?c=TEST&s=ua&page=1 HTTP/1.1", "comics", false),
            (
                "POST /comics/advanced-search?page=1 HTTP/1.1",
                "search",
                false,
            ),
            (
                "GET /users/favourite?s=dd&page=1 HTTP/1.1",
                "favorites",
                true,
            ),
            (
                "GET /users/favourite?s=da&page=1 HTTP/1.1",
                "favorites",
                false,
            ),
            (
                "GET /comics/leaderboard?tt=D30&ct=VC HTTP/1.1",
                "ranking",
                false,
            ),
        ];
        for (expected, operation, newest) in cases {
            let listener = TcpListener::bind("127.0.0.1:0").unwrap();
            let address = listener.local_addr().unwrap();
            let server = std::thread::spawn(move || {
                let (mut stream, _) = listener.accept().unwrap();
                stream
                    .set_read_timeout(Some(Duration::from_secs(3)))
                    .unwrap();
                let mut rx = BufReader::new(&stream);
                let mut line = String::new();
                rx.read_line(&mut line).unwrap();
                assert_eq!(line.trim_end(), expected);
                let mut length = 0;
                loop {
                    line.clear();
                    assert_ne!(rx.read_line(&mut line).unwrap(), 0);
                    if line == "\r\n" {
                        break;
                    }
                    if let Some((key, value)) = line.split_once(':') {
                        if key.eq_ignore_ascii_case("content-length") {
                            length = value.trim().parse().unwrap();
                        }
                    }
                }
                if operation == "search" {
                    let mut body = vec![0; length];
                    std::io::Read::read_exact(&mut rx, &mut body).unwrap();
                    let data: Value = serde_json::from_slice(&body).unwrap();
                    assert_eq!(data["sort"], "da");
                    assert_eq!(data["keyword"], "test");
                }
                let entries = if operation == "ranking" {
                    json!([])
                } else {
                    json!({"docs":[],"page":1,"pages":0,"total":0,"limit":20})
                };
                let body = json!({"code":200,"data":{"comics":entries}}).to_string();
                write!(
                    stream,
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
                    body.len()
                )
                .unwrap();
            });
            let client = Client::builder()
                .no_proxy()
                .timeout(Duration::from_secs(5))
                .build()
                .unwrap();
            let api = Api {
                images: client.clone(),
                client,
                deadline: None,
                token: HeaderValue::from_static(""),
                test_origin: Some(Url::parse(&format!("http://{address}/")).unwrap()),
            };
            match operation {
                "comics" => {
                    api.comics(Some("TEST"), Sort::Default, 1).unwrap();
                }
                "search" => {
                    api.search("test", &[], Sort::Oldest, 1).unwrap();
                }
                "favorites" => {
                    api.favourites(newest, 1).unwrap();
                }
                _ => {
                    api.extra(Extra::Ranking {
                        period: "D30".into(),
                    })
                    .unwrap();
                }
            }
            server.join().unwrap();
        }
    }

    #[test]
    fn route_preserves_id_as_one_segment() {
        assert_eq!(
            paged(route(&["comics", "a/b", "eps"]).unwrap(), 2)
                .unwrap()
                .as_str(),
            "https://picaapi.picacomic.com/comics/a%2Fb/eps?page=2"
        );
        assert!(paged(route(&["comics"]).unwrap(), 0).is_err());
    }
}
