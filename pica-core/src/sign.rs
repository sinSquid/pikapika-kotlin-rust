// Protocol constants and signing order from niuhuan/pica-go (see LICENSE-pica-go).
pub(crate) const API_KEY: &str = "C69BAF41DA5ABD1FFEDC6D2FEA56B";
#[cfg(test)]
const TEST_NONCE: &str = "b1ab87b4800d4d4590a11701b8551afa";
const KEY: &str = "~d}$Q7$eIni=V)9\\RK/P.RM4;9[7|@/CA}b~OW!3?EV`:<>M7pddUBL5n|0/*Cn";

pub fn new_nonce() -> crate::Result<String> {
    use ring::rand::{SecureRandom, SystemRandom};
    let mut bytes = [0u8; 16];
    SystemRandom::new()
        .fill(&mut bytes)
        .map_err(|_| crate::Error::RandomSource)?;
    Ok(bytes.iter().map(|b| format!("{b:02x}")).collect())
}

pub fn signature(uri: &str, time: u64, nonce: &str, method: &str) -> String {
    let raw = format!("{uri}{time}{nonce}{method}{API_KEY}").to_ascii_lowercase();
    let key = ring::hmac::Key::new(ring::hmac::HMAC_SHA256, KEY.as_bytes());
    ring::hmac::sign(&key, raw.as_bytes())
        .as_ref()
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect()
}

#[test]
fn signs_encoded_query_in_wire_order() {
    assert_eq!(
        signature(
            "comics?c=%E6%B5%8B%E8%AF%95&s=dd&page=2",
            1700000000,
            TEST_NONCE,
            "GET"
        ),
        "cac2e6c02f97bbaf9f13eaa146613d0db8ed5e070b9bcb36e552f4ea33e98b75"
    );
}

#[test]
fn consecutive_requests_have_independent_nonces_and_signatures() {
    let a = new_nonce().unwrap();
    let b = new_nonce().unwrap();
    assert_eq!(a.len(), 32);
    assert!(a
        .bytes()
        .all(|c| c.is_ascii_hexdigit() && !c.is_ascii_uppercase()));
    assert_ne!(a, b);
    assert_ne!(
        signature("comics/id/favourite", 42, &a, "POST"),
        signature("comics/id/favourite", 42, &b, "POST")
    );
}
