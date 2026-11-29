use crate::{CoreError, FocusSession, TaskChunk, VocabItem};
use serde::{Deserialize, Serialize};

#[derive(Debug, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct Delta {
    pub vocabs: Vec<VocabItem>,
    pub tasks: Vec<TaskChunk>,
    pub sessions: Vec<FocusSession>,
}

pub fn encode(
    v: Vec<VocabItem>,
    t: Vec<TaskChunk>,
    s: Vec<FocusSession>,
) -> Result<String, CoreError> {
    serde_json::to_string(&Delta {
        vocabs: v,
        tasks: t,
        sessions: s,
    })
    .map_err(|e| CoreError::JsonError { msg: e.to_string() })
}

pub fn decode(payload: &str) -> Result<Delta, CoreError> {
    serde_json::from_str(payload).map_err(|e| CoreError::JsonError { msg: e.to_string() })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn encodes_canonical_delta_schema_and_decodes_partial_payloads() {
        let encoded = encode(vec![], vec![], vec![]).expect("encode empty delta");
        assert_eq!(encoded, r#"{"vocabs":[],"tasks":[],"sessions":[]}"#);

        let partial = decode(r#"{"vocabs":[]}"#).expect("decode partial delta");
        assert!(partial.vocabs.is_empty());
        assert!(partial.tasks.is_empty());
        assert!(partial.sessions.is_empty());

        let err = decode("not-json").expect_err("invalid json must fail");
        assert!(matches!(err, CoreError::JsonError { .. }));
    }
}
