use serde::{Deserialize, Serialize};

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct PageRow {
    pub page_id: String,
    pub blobbed_page: Vec<u8>,
    pub page_status: String,
    pub version: Vec<u8>,
    pub is_main_menu_page: String,
}

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct GetAllYrsPagesPayload {
    pub pages: Vec<PageRow>,
}

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct UnsentLetter {
    pub letter_id: i64,
    pub love_letter: Vec<u8>,
}

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct GetMyUnsentLettersPayload {
    pub letters: Vec<UnsentLetter>,
    /// The drift version the server is on right now. The socket stamps
    /// this onto each LoveLetterFromServer it pushes to the client, so
    /// a stale client can compare on receive and throw away anything
    /// from a dataset it isn't on.
    pub drift_version: String,
}

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct GetReconcileVersionPayload {
    pub reconcile_version: String,
}

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct PageFingerprint {
    pub page_id: String,
    pub fingerprint: String,
}

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct GetPageFingerprintsPayload {
    /// The drift version the server is currently on. The client keeps
    /// this as its target when it later sends ReconcileLetters.
    pub drift_version: String,
    pub pages: Vec<PageFingerprint>,
}
#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
/// One block of a page. Used for the export files and for import.
pub struct Block {
    pub block_id: String,
    pub content: String,
    pub metadata: String,
    pub frac_index: i32,
    /// Whether the page this block belongs to is on the main menu. It is
    /// a fact about the page, carried on every block so the export file
    /// can stay a plain array.
    pub is_main_menu_page: bool,
}

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct ImportedPage {
    pub page_id: String,
    pub blocks: Vec<Block>,
}

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct ImportPagesReply {
    pub pages: Vec<ImportedPage>,
    pub has_more: bool,
}

/// One export zip found in the server's downloads folder. `path` is the
/// server's own path, which is what an ImportPages request has to carry.
#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct ExportZip {
    pub file_name: String,
    pub path: String,
}

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct ListExportZipsReply {
    /// Newest name first. Empty when the folder is missing or holds none.
    pub zips: Vec<ExportZip>,
}

#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct GetUnappliedLetterTargetsPayload {
    /// (letter_id, target page) of each unapplied letter.
    pub letters: Vec<(i64, String)>,
}
