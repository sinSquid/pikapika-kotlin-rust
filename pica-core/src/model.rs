use serde::{Deserialize, Deserializer, Serialize};

#[derive(Deserialize)]
#[serde(untagged)]
enum WireNumber {
    Number(u32),
    Text(String),
}
fn optional_count<'de, D: Deserializer<'de>>(d: D) -> Result<Option<u64>, D::Error> {
    let value = serde_json::Value::deserialize(d)?;
    Ok(value.as_u64().or_else(|| value.as_str()?.parse().ok()))
}

fn number<'de, D: Deserializer<'de>>(d: D) -> Result<u32, D::Error> {
    match WireNumber::deserialize(d)? {
        WireNumber::Number(n) => Ok(n),
        WireNumber::Text(s) => s.parse().map_err(serde::de::Error::custom),
    }
}
#[derive(Debug, Deserialize, Serialize)]
pub struct Page<T> {
    pub docs: Vec<T>,
    #[serde(deserialize_with = "number")]
    pub page: u32,
    #[serde(deserialize_with = "number")]
    pub pages: u32,
    #[serde(deserialize_with = "number")]
    pub limit: u32,
    #[serde(deserialize_with = "number")]
    pub total: u32,
}
#[derive(Debug, Clone, Deserialize, Serialize)]
pub struct Media {
    #[serde(rename = "fileServer")]
    pub file_server: String,
    pub path: String,
}
#[derive(Debug, Deserialize, Serialize)]
pub struct Profile {
    #[serde(rename = "_id")]
    pub id: String,
    pub name: String,
}
#[derive(Debug, Deserialize, Serialize)]
pub struct Category {
    pub title: String,
    pub thumb: Option<Media>,
    #[serde(default, rename = "isWeb")]
    pub is_web: bool,
}
#[derive(Debug, Clone, Deserialize, Serialize)]
pub struct Comic {
    #[serde(rename = "_id")]
    pub id: String,
    pub title: String,
    pub author: Option<String>,
    pub thumb: Option<Media>,
}
#[derive(Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Detail {
    #[serde(flatten)]
    pub comic: Comic,
    #[serde(rename = "created_at", alias = "createdAt")]
    pub created_at: Option<String>,
    pub description: Option<String>,
    pub categories: Vec<String>,
    pub tags: Vec<String>,
    #[serde(
        rename(deserialize = "updated_at", serialize = "updatedAt"),
        alias = "updatedAt"
    )]
    pub updated_at: Option<String>,
    pub chinese_team: Option<String>,
    #[serde(rename = "_creator")]
    pub creator: Option<Creator>,

    pub is_liked: Option<bool>,
    #[serde(default, deserialize_with = "number")]
    pub likes_count: u32,
    #[serde(default, deserialize_with = "optional_count")]
    pub views_count: Option<u64>,
    #[serde(default, deserialize_with = "optional_count")]
    pub pages_count: Option<u64>,
    #[serde(default, deserialize_with = "optional_count")]
    pub comments_count: Option<u64>,
    pub is_favourite: bool,
    pub allow_download: Option<bool>,
}
#[derive(Debug, Deserialize, Serialize)]
pub struct Creator {
    #[serde(rename = "_id")]
    pub id: Option<String>,
    pub name: Option<String>,
}
#[derive(Debug, Deserialize, Serialize)]
pub struct Episode {
    #[serde(rename = "_id")]
    pub id: String,
    pub title: String,
    #[serde(deserialize_with = "number")]
    pub order: u32,
}
#[derive(Debug, Deserialize, Serialize)]
pub struct Picture {
    #[serde(rename = "_id")]
    pub id: String,
    pub media: Media,
}
#[derive(Debug, Deserialize, Serialize, PartialEq)]
pub enum FavouriteAction {
    #[serde(rename = "favourite")]
    Added,
    #[serde(rename = "un_favourite")]
    Removed,
}
#[derive(Clone, Copy, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Quality {
    Original,
    High,
    Medium,
    Low,
}
impl Quality {
    pub(crate) fn code(self) -> &'static str {
        match self {
            Self::Original => "original",
            Self::High => "high",
            Self::Medium => "medium",
            Self::Low => "low",
        }
    }
}
#[derive(Clone, Copy, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Sort {
    Default,
    Newest,
    Oldest,
    MostLiked,
    MostViewed,
}
impl Sort {
    pub(crate) fn code(self) -> &'static str {
        match self {
            Self::Default => "ua",
            Self::Newest => "dd",
            Self::Oldest => "da",
            Self::MostLiked => "ld",
            Self::MostViewed => "vd",
        }
    }
}
