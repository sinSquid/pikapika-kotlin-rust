//! Android host calls are blocking and must be made from an IO worker.
use crate::{Api, Error, Media, Quality, Sort};
use jni::{
    objects::{JObject, JString},
    sys::{jbyteArray, jstring},
    JNIEnv,
};
use serde::Deserialize;
use std::sync::Mutex;
static BASE: Mutex<Option<Api>> = Mutex::new(None);
fn client() -> Result<Api, Error> {
    let mut base = BASE.lock().map_err(|_| Error::Invalid("HTTP client"))?;
    if let Some(api) = base.as_ref() {
        return Ok(api.clone());
    }
    let api = Api::new()?;
    *base = Some(api.clone());
    Ok(api)
}
#[no_mangle]
pub extern "system" fn Java_app_pikapika_nativeclient_NativeCore_configureNetwork(
    mut env: JNIEnv,
    _: JObject,
    proxy: JString,
    api_ip: JString,
    image_ip: JString,
) {
    let result = (|| -> Result<(), Failure> {
        let text: String = env.get_string(&proxy)?.into();
        let parse = |s: String| {
            if s.is_empty() {
                Ok(None)
            } else {
                s.parse::<std::net::IpAddr>()
                    .map(Some)
                    .map_err(|_| Failure::Data)
            }
        };
        let api_ip = parse(env.get_string(&api_ip)?.into())?;
        let image_ip = parse(env.get_string(&image_ip)?.into())?;
        let api = Api::with_network(
            if text.is_empty() { None } else { Some(&text) },
            api_ip,
            image_ip,
        )?;
        *BASE.lock().map_err(|_| Failure::Data)? = Some(api);
        Ok(())
    })();
    if let Err(e) = result {
        e.raise(&mut env)
    }
}

enum Failure {
    Api(Error),
    Jni,
    Data,
}
impl From<Error> for Failure {
    fn from(error: Error) -> Self {
        Self::Api(error)
    }
}
impl From<jni::errors::Error> for Failure {
    fn from(_: jni::errors::Error) -> Self {
        Self::Jni
    }
}
impl Failure {
    fn raise(self, env: &mut JNIEnv) {
        if env.exception_check().unwrap_or(true) {
            return;
        }
        let (class, message) = match self {
            Self::Api(Error::Service { status, code, .. })
                if status.as_u16() == 401 || code == Some(401) =>
            {
                ("java/lang/SecurityException", "账号凭据或会话无效")
            }
            Self::Api(Error::Transport(error)) => {
                let error = error.without_url();
                let mut cause: &dyn std::error::Error = &error;
                while let Some(source) = cause.source() {
                    cause = source;
                }
                let _ = env.throw_new("java/io/IOException", format!("网络请求失败：{cause}"));
                return;
            }
            Self::Api(_) => ("java/io/IOException", "接口未返回预期结果"),
            Self::Jni => ("java/lang/IllegalStateException", "原生数据转换失败"),
            Self::Data => ("java/lang/IllegalArgumentException", "无效的浏览数据"),
        };
        let _ = env.throw_new(class, message);
    }
}

#[no_mangle]
pub extern "system" fn Java_app_pikapika_nativeclient_NativeCore_login(
    mut env: JNIEnv,
    _: JObject,
    account: JString,
    password: JString,
) -> jstring {
    let result = (|| -> Result<_, Failure> {
        let account: String = env.get_string(&account)?.into();
        let password: String = env.get_string(&password)?.into();
        let token = client()?.login(&account, &password)?;
        Ok(env.new_string(token)?.into_raw())
    })();
    result.unwrap_or_else(|error| {
        error.raise(&mut env);
        std::ptr::null_mut()
    })
}

fn session(env: &mut JNIEnv, token: JString) -> Result<Api, Failure> {
    let token: String = env.get_string(&token)?.into();
    let mut api = client()?;
    api.restore_session(&token)?;
    Ok(api)
}

#[no_mangle]
pub extern "system" fn Java_app_pikapika_nativeclient_NativeCore_validateSession(
    mut env: JNIEnv,
    _: JObject,
    token: JString,
) {
    if let Err(error) = session(&mut env, token).and_then(|api| Ok(api.profile()?)) {
        error.raise(&mut env);
    }
}

#[derive(Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
enum Browse {
    Favourites {
        page: u32,
    },
    ToggleFavourite {
        id: String,
    },
    Pictures {
        id: String,
        order: u32,
        quality: Quality,
        page: u32,
    },
    Categories,
    Comics {
        field: Option<String>,
        category: Option<String>,
        sort: Sort,
        page: u32,
    },
    Search {
        keyword: String,
        categories: Vec<String>,
        sort: Sort,
        page: u32,
    },
    Detail {
        id: String,
    },
    Episodes {
        id: String,
        page: u32,
    },
}
#[no_mangle]
pub extern "system" fn Java_app_pikapika_nativeclient_NativeCore_browse(
    mut env: JNIEnv,
    _: JObject,
    token: JString,
    request: JString,
) -> jstring {
    let result = (|| -> Result<_, Failure> {
        let api = session(&mut env, token)?;
        let text: String = env.get_string(&request)?.into();
        let data = match serde_json::from_str(&text).map_err(|_| Failure::Data)? {
            Browse::Pictures {
                id,
                order,
                quality,
                page,
            } => serde_json::to_string(&api.pictures(&id, order, quality, page)?),
            Browse::Favourites { page } => serde_json::to_string(&api.favourites(true, page)?),
            Browse::ToggleFavourite { id } => serde_json::to_string(&api.toggle_favourite(&id)?),
            Browse::Categories => serde_json::to_string(&api.categories()?),
            Browse::Comics {
                field,
                category,
                sort,
                page,
            } => serde_json::to_string(&api.filtered_comics(
                field.as_deref().unwrap_or("c"),
                category.as_deref(),
                sort,
                page,
            )?),
            Browse::Search {
                keyword,
                categories,
                sort,
                page,
            } => serde_json::to_string(&api.search(&keyword, &categories, sort, page)?),
            Browse::Detail { id } => serde_json::to_string(&api.detail(&id)?),
            Browse::Episodes { id, page } => serde_json::to_string(&api.episodes(&id, page)?),
        }
        .map_err(|_| Failure::Data)?;
        Ok(env.new_string(data)?.into_raw())
    })();
    result.unwrap_or_else(|e| {
        e.raise(&mut env);
        std::ptr::null_mut()
    })
}
#[no_mangle]
pub extern "system" fn Java_app_pikapika_nativeclient_NativeCore_cover(
    mut env: JNIEnv,
    _: JObject,
    server: JString,
    path: JString,
) -> jbyteArray {
    let result = (|| -> Result<_, Failure> {
        let media = Media {
            file_server: env.get_string(&server)?.into(),
            path: env.get_string(&path)?.into(),
        };
        let bytes = client()?.image(&media)?;
        Ok(env.byte_array_from_slice(&bytes)?.into_raw())
    })();
    result.unwrap_or_else(|e| {
        e.raise(&mut env);
        std::ptr::null_mut()
    })
}

#[no_mangle]
pub extern "system" fn Java_app_pikapika_nativeclient_NativeCore_extra(
    mut env: JNIEnv,
    _: JObject,
    token: JString,
    request: JString,
) -> jstring {
    let result = (|| -> Result<_, Failure> {
        let token: String = env.get_string(&token)?.into();
        let mut api = client()?;
        if !token.is_empty() {
            api.restore_session(&token)?;
        }
        let input: String = env.get_string(&request)?.into();
        let op = serde_json::from_str(&input).map_err(|_| Failure::Data)?;
        Ok(env.new_string(api.extra(op)?.to_string())?.into_raw())
    })();
    result.unwrap_or_else(|e| {
        e.raise(&mut env);
        std::ptr::null_mut()
    })
}
