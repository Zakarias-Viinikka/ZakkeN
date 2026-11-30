use error_stuff::CqrsErr;
use protocol::error::DbError;
use web_internal_db::db_helper;

pub async fn run_in_transaction<Fut, F, T>(work: F) -> Result<T, CqrsErr>
where
    F: FnOnce() -> Fut,
    Fut: std::future::Future<Output = Result<T, CqrsErr>>,
{
    let we_own = !db_helper::are_we_in_middle_of_transaction().await?.value;
    if we_own {
        db_helper::begin_all_or_nothing().await?;
    }
    match work().await {
        Ok(value) => {
            if we_own {
                // A failed commit leaves the transaction open. Propagating the
                // error alone would then let the next caller see "already in a
                // transaction", join the zombie one, and silently write into a
                // transaction that never commits. Nothing here can finish a
                // failed commit, so at least try to roll it back and say in the
                // error that the rollback is what is being reported.
                if let Err(commit_err) = db_helper::everything_went_perfectly().await {
                    let rollback = db_helper::regret_everything().await;
                    return Err(commit_failed(commit_err, rollback));
                }
            }
            Ok(value)
        }
        Err(e) => {
            if we_own {
                // The work failed, so its error is what the caller needs. A
                // rollback that also fails means the transaction may still be
                // open and later writes will join it and never commit, so that
                // has to reach the caller too — but as the cause of the
                // original error, not in place of it.
                if let Err(rollback_err) = db_helper::regret_everything().await {
                    return Err(CqrsErr::DbErrorContainer(DbError::SqlExecuteFail(format!(
                        "run_in_transaction: work failed and the rollback failed, so the \
                         transaction may still be open and later writes will join it and never \
                         commit. work error: {e:?}. rollback error: {rollback_err:?}"
                    ))));
                }
            }
            Err(e)
        }
    }
}

/// Commit failed and that is what the caller gets. The rollback runs first so
/// the transaction isn't left open; whether it worked is folded into the
/// message, because there is nowhere else to put it. This crate has no logger
/// (it is shared by the web client and Android, and `println!` is a no-op on
/// wasm), so an error is the only channel that reaches anyone.
fn commit_failed(commit_err: DbError, rollback: Result<(), DbError>) -> CqrsErr {
    match rollback {
        Ok(()) => CqrsErr::DbErrorContainer(commit_err),
        Err(rollback_err) => CqrsErr::DbErrorContainer(DbError::SqlExecuteFail(format!(
            "run_in_transaction: commit failed and the rollback after it failed too, so the \
             transaction is probably still open and later writes will join it and never commit. \
             commit error: {commit_err:?}. rollback error: {rollback_err:?}"
        ))),
    }
}
