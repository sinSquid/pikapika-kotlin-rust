// Supply account and password as two lines on stdin. Output contains no credentials or titles.
use pikapika_core::{Api, Comic, FavouriteAction, Quality, Sort};
use std::{
    error::Error,
    io::{self, BufRead},
};
type Check<T> = Result<T, Box<dyn Error>>;
fn first<T>(items: &[T]) -> Check<&T> {
    items.first().ok_or_else(|| "empty sample".into())
}
fn favourite_ids(api: &Api, newest_first: bool) -> Check<std::collections::BTreeSet<String>> {
    let page = api.favourites(newest_first, 1)?;
    let mut ids: std::collections::BTreeSet<_> = page.docs.into_iter().map(|c| c.id).collect();
    for n in 2..=page.pages {
        let next = api.favourites(newest_first, n)?;
        assert_eq!(next.page, n);
        ids.extend(next.docs.into_iter().map(|c| c.id));
    }
    assert_eq!(ids.len(), page.total as usize);
    println!("favourites: {} items, {} pages", ids.len(), page.pages);
    Ok(ids)
}
fn check_favourite(api: &Api, comics: &[Comic]) -> Check<()> {
    let before = favourite_ids(api, true)?;
    let mut sample = None;
    for c in comics.iter().take(10) {
        if !before.contains(&c.id) && !api.detail(&c.id)?.is_favourite {
            sample = Some(&c.id);
            break;
        }
    }
    let id = sample.ok_or("no uncollected sample")?;
    println!("Testing previously uncollected comic {id}");
    let added = (|| -> Check<()> {
        if api.toggle_favourite(id)? != FavouriteAction::Added {
            return Err("unexpected add response".into());
        }
        if !api.detail(id)?.is_favourite {
            return Err("added state not visible in detail".into());
        }
        if !api.favourites(true, 1)?.docs.iter().any(|c| c.id == *id) {
            return Err("added item not visible on first favourites page".into());
        }
        Ok(())
    })();
    // Read back even after an ambiguous write; only toggle again if the state actually changed.
    if api.detail(id)?.is_favourite {
        std::thread::sleep(std::time::Duration::from_secs(3));
        let removed = api.toggle_favourite(id);
        println!("removal response: {removed:?}");
        let mut restored = false;
        for _ in 0..5 {
            if !api.detail(id)?.is_favourite {
                restored = true;
                break;
            }
            std::thread::sleep(std::time::Duration::from_secs(1));
        }
        if !restored {
            return Err(format!("favourite state still set for {id}").into());
        }
        if removed? != FavouriteAction::Removed {
            return Err("unexpected removal response".into());
        }
    }
    if api.favourites(true, 1)?.docs.iter().any(|c| c.id == *id) {
        return Err("removed item still listed".into());
    }
    if favourite_ids(api, true)? != before {
        return Err("favourites differ from initial snapshot".into());
    }
    added?;
    println!("favourite add/read/remove and original state verified");
    Ok(())
}
fn main() -> Check<()> {
    let mut lines = io::stdin().lock().lines();
    let account = lines.next().ok_or("missing account")??;
    let password = lines.next().ok_or("missing password")??;
    let mut api = Api::new()?;
    let token = api.login(&account, &password)?;
    let mut api = Api::new()?;
    api.restore_session(&token)?;
    assert!(!api.profile()?.id.is_empty());
    println!("login, restored token and profile OK");
    let categories = api.categories()?;
    let category = categories
        .iter()
        .find(|c| !c.is_web && !c.title.is_empty())
        .ok_or("missing category")?;
    let filtered = api.comics(Some(&category.title), Sort::Newest, 1)?;
    first(&filtered.docs)?;
    let list = api.comics(None, Sort::Newest, 1)?;
    assert!(list.pages > 1);
    assert_eq!(api.comics(None, Sort::Newest, 2)?.page, 2);
    let comic = first(&list.docs)?;
    let search = api.search(&comic.title, &[], Sort::Newest, 1)?;
    let sample = first(&search.docs)?;
    let detail = api.detail(&sample.id)?;
    assert_eq!(detail.comic.id, sample.id);
    if let Some(c) = detail.categories.first() {
        let result = api.search(
            &detail.comic.title,
            std::slice::from_ref(c),
            Sort::Newest,
            1,
        )?;
        assert!(result.docs.iter().any(|c| c.id == sample.id));
        println!("category-scoped search OK");
    }
    let cover = detail.comic.thumb.as_ref().ok_or("missing cover")?;
    let cover = image::load_from_memory(&api.image(cover)?)?;
    println!(
        "categories, filtered listing, page 2, search, detail and cover {}x{} OK",
        cover.width(),
        cover.height()
    );
    let eps = api.episodes(&sample.id, 1)?;
    let ep = first(&eps.docs)?;
    for quality in [
        Quality::Original,
        Quality::Low,
        Quality::Medium,
        Quality::High,
    ] {
        let pages = api.pictures(&sample.id, ep.order, quality, 1)?;
        let img = image::load_from_memory(&api.image(&first(&pages.docs)?.media)?)?;
        println!("chapter image {}x{} decoded", img.width(), img.height());
        if pages.pages > 1 {
            assert_eq!(api.pictures(&sample.id, ep.order, quality, 2)?.page, 2);
            println!("picture page 2 OK");
        }
    }
    assert_eq!(favourite_ids(&api, true)?, favourite_ids(&api, false)?);
    let broad = api.search("恋", &[], Sort::Newest, 1)?;
    if broad.pages > 1 {
        let second = api.search("恋", &[], Sort::Newest, 2)?;
        assert_eq!(second.page, 2);
        assert!(!second.docs.is_empty());
        assert!(!broad
            .docs
            .iter()
            .any(|a| second.docs.iter().any(|b| b.id == a.id)));
        println!("search page 2 distinct results OK");
    }
    let mut episode_page_checked = false;
    for c in broad.docs.iter().chain(list.docs.iter()).take(16) {
        let first = api.episodes(&c.id, 1)?;
        if first.pages > 1 {
            let next = api.episodes(&c.id, 2)?;
            assert_eq!(next.page, 2);
            assert!(!next.docs.is_empty());
            assert!(!first
                .docs
                .iter()
                .any(|a| next.docs.iter().any(|b| a.id == b.id)));
            episode_page_checked = true;
            break;
        }
    }
    println!("episode directory page 2 checked: {episode_page_checked}");
    let mut invalid = Api::new()?;
    invalid.restore_session("invalid-regression-test-token")?;
    match invalid.profile() {
        Err(pikapika_core::Error::Service { status, code, .. })
            if status.as_u16() == 401 || code == Some(401) =>
        {
            println!("invalid token rejected OK")
        }
        other => {
            return Err(format!(
                "unexpected invalid-session result: {}",
                if other.is_ok() {
                    "success"
                } else {
                    "other error"
                }
            )
            .into())
        }
    }

    if std::env::args().any(|arg| arg == "--extended") {
        use pikapika_core::Extra;
        use serde_json::json;
        for (name, op) in [
            ("profile", json!({"op":"account"})),
            ("random", json!({"op":"random"})),
            ("ranking", json!({"op":"ranking","period":"D7"})),
            ("collections", json!({"op":"collections"})),
            (
                "recommendations",
                json!({"op":"recommendations","id":sample.id}),
            ),
            (
                "comments",
                json!({"op":"comments","kind":"comic","id":sample.id,"page":1}),
            ),
            ("my comments", json!({"op":"my_comments","page":1})),
        ] {
            let data = api.extra(serde_json::from_value::<Extra>(op)?)?;
            assert!(data.is_array() || data.is_object());
            println!("{name}: decoded");
        }
        let games = api.extra(Extra::Games { page: 1 })?;
        let id = games["docs"][0]["_id"].as_str().ok_or("no game sample")?;
        let game = api.extra(Extra::Game { id: id.to_owned() })?;
        assert_eq!(game["_id"], id);
        println!("games and game detail: decoded");
    }
    if std::env::args().any(|a| a == "--toggle-favourite") {
        check_favourite(&api, &list.docs)?;
    }
    Ok(())
}
