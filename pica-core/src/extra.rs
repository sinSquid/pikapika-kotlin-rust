//! Additional Android features, following pica-go's endpoint and payload conventions.
use super::*;
#[derive(Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum Extra {
    Register {
        form: Box<Registration>,
    },
    Forgot {
        email: String,
    },
    Reset {
        email: String,
        question: u32,
        answer: String,
    },
    Account,
    Punch,
    Slogan {
        value: String,
    },
    Password {
        old: String,
        new: String,
    },
    Avatar {
        jpeg: String,
    },
    Knights,
    Keywords,
    GameLinks {
        url: String,
    },
    Random,
    Ranking {
        period: String,
    },
    Recommendations {
        id: String,
    },
    Collections,
    Games {
        page: u32,
    },
    Game {
        id: String,
    },
    Comments {
        kind: Thread,
        id: String,
        page: u32,
    },
    Post {
        kind: Thread,
        id: String,
        content: String,
    },
    LikeComic {
        id: String,
    },
    LikeComment {
        id: String,
    },
    MyComments {
        page: u32,
    },
}
#[derive(Deserialize, serde::Serialize)]
pub struct Registration {
    email: String,
    password: String,
    name: String,
    birthday: String,
    gender: String,
    question1: String,
    answer1: String,
    question2: String,
    answer2: String,
    question3: String,
    answer3: String,
}
#[derive(Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Thread {
    Comic,
    Game,
    Comment,
}
impl Thread {
    fn segment(&self) -> &'static str {
        match self {
            Self::Comic => "comics",
            Self::Game => "games",
            Self::Comment => "comments",
        }
    }
}
impl Api {
    pub fn extra(&self, op: Extra) -> Result<Value> {
        use Extra::*;
        let write = |method, segments: &[&str], body| {
            self.request(method, route(segments)?, body, Quality::Original, "")
        };
        match op {
            Register { form } => write(Method::POST, &["auth", "register"], Some(json!(form))),
            Forgot { email } => write(
                Method::POST,
                &["auth", "forgot-password"],
                Some(json!({"email":email})),
            ),
            Reset {
                email,
                question,
                answer,
            } => write(
                Method::POST,
                &["auth", "reset-password"],
                Some(json!({"email":email,"questionNo":question,"answer":answer})),
            ),
            Account => self.get(route(&["users", "profile"])?, "user"),
            Punch => write(Method::POST, &["users", "punch-in"], None),
            Slogan { value } => write(
                Method::PUT,
                &["users", "profile"],
                Some(json!({"slogan":value})),
            ),
            Password { old, new } => write(
                Method::PUT,
                &["users", "password"],
                Some(json!({"old_password":old,"new_password":new})),
            ),
            Avatar { jpeg } => write(
                Method::PUT,
                &["users", "avatar"],
                Some(json!({"avatar":format!("data:image/jpeg;base64,{jpeg}")})),
            ),
            Knights => self.get(route(&["comics", "knight-leaderboard"])?, "users"),
            Keywords => self.get(route(&["keywords"])?, "keywords"),
            GameLinks { url } => {
                use std::io::Read;
                let u = Url::parse(&url).map_err(|_| Error::Invalid("game URL"))?;
                if u.scheme() != "https" {
                    return Err(Error::Invalid("game URL"));
                }
                let mut html = String::new();
                self.images
                    .get(u)
                    .send()?
                    .error_for_status()?
                    .take(2_000_001)
                    .read_to_string(&mut html)
                    .map_err(|_| Error::Invalid("game landing page"))?;
                if html.len() > 2_000_000 {
                    return Err(Error::Invalid("game landing page"));
                }
                Ok(Value::String(html))
            }
            Random => self.get(route(&["comics", "random"])?, "comics"),
            Ranking { period } => {
                let mut u = route(&["comics", "leaderboard"])?;
                u.query_pairs_mut()
                    .append_pair("tt", &period)
                    .append_pair("ct", "VC");
                self.get(u, "comics")
            }
            Recommendations { id } => {
                self.get(route(&["comics", &id, "recommendation"])?, "comics")
            }
            Collections => self.get(route(&["collections"])?, "collections"),
            Games { page } => self.get(paged(route(&["games"])?, page)?, "games"),
            Game { id } => self.get(route(&["games", &id])?, "game"),
            Comments { kind, id, page } => {
                let suffix = if matches!(kind, Thread::Comment) {
                    "childrens"
                } else {
                    "comments"
                };
                self.get(
                    paged(route(&[kind.segment(), &id, suffix])?, page)?,
                    "comments",
                )
            }
            Post { kind, id, content } => {
                let mut path = vec![kind.segment(), &id];
                if !matches!(kind, Thread::Comment) {
                    path.push("comments")
                }
                write(Method::POST, &path, Some(json!({"content":content})))
            }
            LikeComic { id } => write(Method::POST, &["comics", &id, "like"], None),
            LikeComment { id } => write(Method::POST, &["comments", &id, "like"], None),
            MyComments { page } => {
                self.get(paged(route(&["users", "my-comments"])?, page)?, "comments")
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{BufRead, BufReader, Read, Write};
    use std::net::TcpListener;
    #[test]
    fn account_and_comment_writes_use_expected_wire_contracts() {
        let form = json!({"email":"user","password":"sample","name":"reader","birthday":"2000-01-01","gender":"bot","question1":"a","answer1":"1","question2":"b","answer2":"2","question3":"c","answer3":"3"});
        let cases = [
            (
                json!({"op":"register","form":form}),
                "POST",
                "/auth/register",
                form,
            ),
            (
                json!({"op":"forgot","email":"user"}),
                "POST",
                "/auth/forgot-password",
                json!({"email":"user"}),
            ),
            (
                json!({"op":"reset","email":"user","question":2,"answer":"x"}),
                "POST",
                "/auth/reset-password",
                json!({"email":"user","questionNo":2,"answer":"x"}),
            ),
            (
                json!({"op":"password","old":"a","new":"b"}),
                "PUT",
                "/users/password",
                json!({"old_password":"a","new_password":"b"}),
            ),
            (
                json!({"op":"slogan","value":"hello"}),
                "PUT",
                "/users/profile",
                json!({"slogan":"hello"}),
            ),
            (
                json!({"op":"avatar","jpeg":"data"}),
                "PUT",
                "/users/avatar",
                json!({"avatar":"data:image/jpeg;base64,data"}),
            ),
            (
                json!({"op":"punch"}),
                "POST",
                "/users/punch-in",
                Value::Null,
            ),
            (
                json!({"op":"post","kind":"comic","id":"ab","content":"hey"}),
                "POST",
                "/comics/ab/comments",
                json!({"content":"hey"}),
            ),
            (
                json!({"op":"post","kind":"game","id":"ab","content":"hey"}),
                "POST",
                "/games/ab/comments",
                json!({"content":"hey"}),
            ),
            (
                json!({"op":"post","kind":"comment","id":"ab","content":"hey"}),
                "POST",
                "/comments/ab",
                json!({"content":"hey"}),
            ),
            (
                json!({"op":"like_comment","id":"ab"}),
                "POST",
                "/comments/ab/like",
                Value::Null,
            ),
            (
                json!({"op":"like_comic","id":"ab"}),
                "POST",
                "/comics/ab/like",
                Value::Null,
            ),
        ];
        for (op, method, path, body) in cases {
            let listener = TcpListener::bind("127.0.0.1:0").unwrap();
            let addr = listener.local_addr().unwrap();
            let worker = std::thread::spawn(move || {
                let (mut stream, _) = listener.accept().unwrap();
                let mut reader = BufReader::new(&stream);
                let mut line = String::new();
                reader.read_line(&mut line).unwrap();
                assert_eq!(line.trim(), format!("{method} {path} HTTP/1.1"));
                let mut len = 0;
                loop {
                    line.clear();
                    reader.read_line(&mut line).unwrap();
                    if line.trim().is_empty() {
                        break;
                    }
                    if let Some((k, v)) = line.split_once(':') {
                        if k.eq_ignore_ascii_case("content-length") {
                            len = v.trim().parse().unwrap()
                        }
                    }
                }
                let mut data = vec![0; len];
                reader.read_exact(&mut data).unwrap();
                assert_eq!(
                    if len == 0 {
                        Value::Null
                    } else {
                        serde_json::from_slice(&data).unwrap()
                    },
                    body
                );
                let bytes = br#"{"code":200,"data":{"action":"ok"}}"#;
                write!(
                    stream,
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    bytes.len()
                )
                .unwrap();
                stream.write_all(bytes).unwrap();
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
                token: HeaderValue::from_static("fixture"),
                test_origin: Some(Url::parse(&format!("http://{addr}/")).unwrap()),
            };
            let out = api.extra(serde_json::from_value(op).unwrap()).unwrap();
            assert_eq!(out["action"], "ok");
            worker.join().unwrap();
        }
    }
}
