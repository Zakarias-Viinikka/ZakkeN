use crate::allowed_requests::do_request;
use crate::telephone::Telephone;
use db_wrapper::android_mascot::LiveForever;
use queue::Job;
use server_errors::ServerLogEntry;
use std::sync::{Arc, Mutex};
use tokio::sync::mpsc::UnboundedReceiver;

pub fn start(
    mut important_rx: UnboundedReceiver<Job>,
    mut normal_rx: UnboundedReceiver<Job>,
    mut log_rx: UnboundedReceiver<ServerLogEntry>,
    state: Arc<Mutex<LiveForever>>,
    telephone: Telephone,
) {
    tokio::spawn(async move {
        loop {
            tokio::select! {
                biased;
                Some(job) = important_rx.recv() => {
                    run_job(job, &state, &telephone).await;
                }
                Some(job) = normal_rx.recv() => {
                    run_job(job, &state, &telephone).await;
                }
                Some(entry) = log_rx.recv() => {
                    write_log(entry, &state);
                }
                else => break,
            }
        }
    });
}

async fn run_job(job: Job, state: &Arc<Mutex<LiveForever>>, telephone: &Telephone) {
    let bytes = do_request(
        &job.request,
        job.payload,
        state,
        telephone,
        job.socket_id,
        job.where_the_request_came_from,
    )
    .await;

    let _ = job.reply.send(bytes);
}

fn write_log(entry: ServerLogEntry, state: &Arc<Mutex<LiveForever>>) {
    let db_wrapper = match state.lock() {
        Ok(guard) => guard,
        Err(poisoned) => {
            // This is the one caller that writes logs, so a poisoned lock has
            // nowhere to be recorded except stdout. It is not recovered from:
            // the panic that poisoned the mutex may have left the connection
            // mid-transaction, and handing that to the next request is how a
            // bad state reaches disk. Every request refuses instead, and this
            // line is the only signal in the server's log.
            println!(
                "[{}] server: ERROR in queue_executor::write_log: the db mutex is poisoned, \
                 dropping this log row: {poisoned}",
                crate::logging::timestamp()
            );
            return;
        }
    };
    if let Err(e) = db_core::db::operations_logs::insert_log(
        &db_wrapper,
        entry.timestamp,
        entry.level.as_str(),
        entry.category.as_str(),
        &entry.source,
        &entry.session_id,
        &entry.message,
    ) {
        println!(
            "[{}] server: ERROR in queue_executor::write_log: couldn't write a log row: {e:?}",
            crate::logging::timestamp()
        );
    }
}
