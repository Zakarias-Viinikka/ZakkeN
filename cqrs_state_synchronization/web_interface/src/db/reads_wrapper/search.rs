use std::collections::HashMap;

use client_table_blueprints::tbl_every_block_in_existence::{
    self, CONTENT, ID_OF_PAGE_I_BELONG_TO, IS_TITLE, MY_ID_AS_GIVEN_BY_YRS, PAGE_IS_DISABLED,
};
use client_table_blueprints::tbl_pages;
use protocol::schema_helper::DestructDbReturnCol;
use protocol::error::DbError;
use protocol::payload::{GetDataIn, JoinType, SearchFts5In, SelectArgument, SelectArguments};
use web_internal_db::db_helper;

use super::destruct::{
    destruct_entire_get_all_menu_pages, destruct_id, destruct_page_id, destruct_title,
};
use crate::complex_state::LocalPages;

pub async fn search_page_titles(text_to_lookup: &str) -> Result<Vec<LocalPages>, DbError> {
    // FTS5 trigram MATCH requires at least three characters per search term.
    // Shorter terms use a normal read and Rust substring matching.
    if text_to_lookup.trim().is_empty()
        || text_to_lookup
            .split_whitespace()
            .any(|word| word.chars().count() < 3)
    {
        let out = db_helper::get_data(GetDataIn {
            table_name: tbl_every_block_in_existence::TABLE_NAME.into(),
            arguments: SelectArguments::Two {
                first: SelectArgument::XEqualY {
                    x: IS_TITLE.name.to_string(),
                    y: "true".to_string(),
                },
                join: JoinType::And,
                second: SelectArgument::XEqualY {
                    x: PAGE_IS_DISABLED.name.to_string(),
                    y: "false".to_string(),
                },
            },
            columns_to_read: vec![
                "id".to_string(),
                CONTENT.name.to_string(),
                MY_ID_AS_GIVEN_BY_YRS.name.to_string(),
                ID_OF_PAGE_I_BELONG_TO.name.to_string(),
            ],
        })
        .await?;

        let mut result = Vec::new();
        for row in out.rows {
            let page = destruct_entire_get_all_menu_pages(row)?;
            if title_matches_query(&page.title, text_to_lookup) {
                result.push(page);
            }
        }
        return Ok(result);
    }

    let search_out = db_helper::search_fts5(SearchFts5In {
        table_name: tbl_every_block_in_existence::TABLE_NAME.into(),
        text_to_lookup: text_to_lookup.to_string(),
    })
    .await?;

    let mut matching_ids = Vec::new();
    for row in search_out.rows {
        let rowid_col = row
            .cols
            .into_iter()
            .next()
            .ok_or_else(|| DbError::ColDestructFail("search row missing rowid".into()))?;
        matching_ids.push(destruct_id(rowid_col)?.to_string());
    }

    if matching_ids.is_empty() {
        return Ok(Vec::new());
    }

    let out = db_helper::get_data(GetDataIn {
        table_name: tbl_every_block_in_existence::TABLE_NAME.into(),
        arguments: SelectArguments::Three {
            first: SelectArgument::XInY {
                x: "id".to_string(),
                y: matching_ids,
            },
            join: JoinType::And,
            second: SelectArgument::XEqualY {
                x: IS_TITLE.name.to_string(),
                y: "true".to_string(),
            },
            join2: JoinType::And,
            third: SelectArgument::XEqualY {
                x: PAGE_IS_DISABLED.name.to_string(),
                y: "false".to_string(),
            },
        },
        columns_to_read: vec![
            "id".to_string(),
            CONTENT.name.to_string(),
            MY_ID_AS_GIVEN_BY_YRS.name.to_string(),
            ID_OF_PAGE_I_BELONG_TO.name.to_string(),
        ],
    })
    .await?;

    let mut result = Vec::new();
    for row in out.rows {
        result.push(destruct_entire_get_all_menu_pages(row)?);
    }
    Ok(result)
}

/// One block whose content matches the query.
#[derive(Clone, Debug)]
pub struct BlockSearchHit {
    pub page_id: String,
    pub content: String,
}

/// Blocks (not just titles) whose content matches the query. Disabled pages are left out.
/// Same fts5 rule as `search_page_titles`: terms shorter than 3 chars can't MATCH in a trigram
/// index, so those read every block and match substrings in Rust.
pub async fn search_blocks(text_to_lookup: &str) -> Result<Vec<BlockSearchHit>, DbError> {
    if text_to_lookup.trim().is_empty() {
        return Ok(Vec::new());
    }

    if text_to_lookup
        .split_whitespace()
        .any(|word| word.chars().count() < 3)
    {
        let out = db_helper::get_data(GetDataIn {
            table_name: tbl_every_block_in_existence::TABLE_NAME.into(),
            arguments: SelectArguments::Single(SelectArgument::XEqualY {
                x: PAGE_IS_DISABLED.name.to_string(),
                y: "false".to_string(),
            }),
            columns_to_read: vec![
                ID_OF_PAGE_I_BELONG_TO.name.to_string(),
                CONTENT.name.to_string(),
            ],
        })
        .await?;

        let mut result = Vec::new();
        for row in out.rows {
            let hit = destruct_block_search_row(row)?;
            if title_matches_query(&hit.content, text_to_lookup) {
                result.push(hit);
            }
        }
        return Ok(result);
    }

    let search_out = db_helper::search_fts5(SearchFts5In {
        table_name: tbl_every_block_in_existence::TABLE_NAME.into(),
        text_to_lookup: text_to_lookup.to_string(),
    })
    .await?;

    let mut matching_ids = Vec::new();
    for row in search_out.rows {
        let rowid_col = row
            .cols
            .into_iter()
            .next()
            .ok_or_else(|| DbError::ColDestructFail("search row missing rowid".into()))?;
        matching_ids.push(destruct_id(rowid_col)?.to_string());
    }

    if matching_ids.is_empty() {
        return Ok(Vec::new());
    }

    let out = db_helper::get_data(GetDataIn {
        table_name: tbl_every_block_in_existence::TABLE_NAME.into(),
        arguments: SelectArguments::Two {
            first: SelectArgument::XInY {
                x: "id".to_string(),
                y: matching_ids,
            },
            join: JoinType::And,
            second: SelectArgument::XEqualY {
                x: PAGE_IS_DISABLED.name.to_string(),
                y: "false".to_string(),
            },
        },
        columns_to_read: vec![
            ID_OF_PAGE_I_BELONG_TO.name.to_string(),
            CONTENT.name.to_string(),
        ],
    })
    .await?;

    let mut result = Vec::new();
    for row in out.rows {
        result.push(destruct_block_search_row(row)?);
    }
    Ok(result)
}

fn destruct_block_search_row(row: protocol::row_col::Row) -> Result<BlockSearchHit, DbError> {
    let mut cols = row.cols.into_iter();
    let (Some(page_id_col), Some(content_col)) = (cols.next(), cols.next()) else {
        return Err(DbError::ColDestructFail(
            "block search row missing columns".into(),
        ));
    };
    Ok(BlockSearchHit {
        page_id: destruct_page_id(page_id_col)?,
        content: destruct_title(content_col)?,
    })
}

fn title_matches_query(title: &str, query: &str) -> bool {
    let lowercase_title = title.to_lowercase();

    query
        .split_whitespace()
        .map(|word| word.to_lowercase())
        .all(|word| lowercase_title.contains(word.as_str()))
}

/// Every enabled page's (page_id, vec_embed). Pages whose vec_embed is empty
/// and disabled pages are left out.
pub async fn get_all_page_vec_embeds() -> Result<Vec<(String, Vec<u8>)>, DbError> {
    let out = db_helper::get_data(GetDataIn {
        table_name: tbl_pages::TABLE_NAME.into(),
        arguments: SelectArguments::Single(SelectArgument::All),
        columns_to_read: vec![
            tbl_pages::PAGE_ID.name.to_string(),
            tbl_pages::VEC_EMBED.name.to_string(),
            tbl_pages::PAGE_STATUS.name.to_string(),
        ],
    })
    .await?;
    let mut result = Vec::new();
    for row in out.rows {
        let mut cols = row.cols.into_iter();
        let (Some(page_id_col), Some(vec_embed_col), Some(page_status_col)) =
            (cols.next(), cols.next(), cols.next())
        else {
            return Err(DbError::ColDestructFail(
                "pages vec_embed row missing columns".into(),
            ));
        };
        let page_id = tbl_pages::PAGE_ID
            .try_destruct_db_col(page_id_col)
            .map_err(DbError::IllegalInput)?
            .ok_or_else(|| DbError::ColDestructFail("page_id was null".into()))?;
        let vec_embed = tbl_pages::VEC_EMBED
            .try_destruct_db_col(vec_embed_col)
            .map_err(DbError::IllegalInput)?
            .ok_or_else(|| DbError::ColDestructFail("vec_embed was null".into()))?;
        let page_status = tbl_pages::PAGE_STATUS
            .try_destruct_db_col(page_status_col)
            .map_err(DbError::IllegalInput)?
            .ok_or_else(|| DbError::ColDestructFail("page_is_disabled was null".into()))?;
        if vec_embed.is_empty() || page_status == "true" {
            continue;
        }
        result.push((page_id, vec_embed));
    }
    Ok(result)
}

/// page id -> title for just the given page ids. Used to label `[[PageNav|id]]` links.
/// Disabled pages are included on purpose, so a link to one still shows its title.
pub async fn get_titles_for_page_ids(
    page_ids: Vec<String>,
) -> Result<HashMap<String, String>, DbError> {
    if page_ids.is_empty() {
        return Ok(HashMap::new());
    }
    let out = db_helper::get_data(GetDataIn {
        table_name: tbl_every_block_in_existence::TABLE_NAME.into(),
        arguments: SelectArguments::Two {
            first: SelectArgument::XInY {
                x: ID_OF_PAGE_I_BELONG_TO.name.to_string(),
                y: page_ids,
            },
            join: JoinType::And,
            second: SelectArgument::XEqualY {
                x: IS_TITLE.name.to_string(),
                y: "true".to_string(),
            },
        },
        columns_to_read: vec![
            CONTENT.name.to_string(),
            ID_OF_PAGE_I_BELONG_TO.name.to_string(),
        ],
    })
    .await?;
    let mut map = HashMap::new();
    for row in out.rows {
        let mut cols = row.cols.into_iter();
        let (Some(title_col), Some(page_id_col)) = (cols.next(), cols.next()) else {
            return Err(DbError::ColDestructFail("title row missing columns".into()));
        };
        map.insert(destruct_page_id(page_id_col)?, destruct_title(title_col)?);
    }
    Ok(map)
}
