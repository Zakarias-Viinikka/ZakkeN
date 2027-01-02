use db_core::db::operations_love_letters;
use db_wrapper::android_mascot::LiveForever;
use protocol::error::DbError;
use protocol::serialization::Convert;
use server_errors::ServErr;
use server_protocol::GetUnappliedLetterTargetsPayload;

/// A client is asking which letters it hasn't acked yet, and which page each targets.
pub fn send_unapplied_letter_targets(state: &LiveForever, sender: Option<&str>) -> Vec<u8> {
    let Some(user_name) = sender else {
        let wrapped: Result<GetUnappliedLetterTargetsPayload, ServErr> =
            Err(ServErr::RejectedBecause(
                "GetUnappliedLetterTargets without a logged-in user".to_string(),
            ));
        return wrapped.to_payload();
    };

    let wrapped: Result<GetUnappliedLetterTargetsPayload, ServErr> =
        id_and_target_page_of_each_unapplied_letter(state, user_name)
            .map(|letters| GetUnappliedLetterTargetsPayload { letters })
            .map_err(ServErr::DbErrorContainer);
    wrapped.to_payload()
}

fn id_and_target_page_of_each_unapplied_letter(
    state: &LiveForever,
    user_name: &str,
) -> Result<Vec<(i64, String)>, DbError> {
    operations_love_letters::get_unsent_letter_ids_for_user(state, user_name)?
        .into_iter()
        .map(|id| Ok((id, operations_love_letters::get_letter_target_page(state, id)?)))
        .collect()
}