use anyhow::Context;
use fastembed::{EmbeddingModel, InitOptions, TextEmbedding};
use tokio::sync::{mpsc, oneshot};

pub fn spawn_task_and_get_handles() -> anyhow::Result<EmbedCallerHandle> {
    let model = TextEmbedding::try_new(InitOptions::new(EmbeddingModel::AllMiniLML6V2))
        .context("failed to load embedding model")?;

    let (tx_send_text_to_thread_that_owns_the_embed_model, rx_receive_text_on_thread_that_owns_the_embed_model) =
        mpsc::channel::<EmbedJob>(32);

    std::thread::spawn(move || {
        thread_that_owns_the_embed_model_and_embeds_text_from_jobs(
            model,
            rx_receive_text_on_thread_that_owns_the_embed_model,
        )
    });

    Ok(EmbedCallerHandle {
        tx_send_text_to_thread_that_owns_the_embed_model,
    })
}

#[derive(Clone)]
pub struct EmbedCallerHandle {
    tx_send_text_to_thread_that_owns_the_embed_model: mpsc::Sender<EmbedJob>,
}

impl EmbedCallerHandle {
    pub async fn embed(&self, text_to_embed: String) -> anyhow::Result<Vec<f32>> {
        let (
            tx_give_embedding_back_to_caller_that_is_waiting_for_it,
            rx_wait_for_embedding_from_thread_that_owns_the_embed_model,
        ) = oneshot::channel();

        self.tx_send_text_to_thread_that_owns_the_embed_model
            .send(EmbedJob {
                text_to_embed,
                tx_give_embedding_back_to_caller_that_is_waiting_for_it,
            })
            .await
            .map_err(|_| anyhow::anyhow!("embed thread is gone"))?;

        rx_wait_for_embedding_from_thread_that_owns_the_embed_model
            .await
            .context("embed thread dropped the job without answering")?
            .map_err(anyhow::Error::msg)
    }
}

struct EmbedJob {
    text_to_embed: String,
    tx_give_embedding_back_to_caller_that_is_waiting_for_it: oneshot::Sender<Result<Vec<f32>, String>>,
}

fn thread_that_owns_the_embed_model_and_embeds_text_from_jobs(
    mut model: TextEmbedding,
    mut rx_receive_text_on_thread_that_owns_the_embed_model: mpsc::Receiver<EmbedJob>,
) {
    while let Some(job) = rx_receive_text_on_thread_that_owns_the_embed_model.blocking_recv() {
        let result = model
            .embed(vec![job.text_to_embed], None)
            .map(|mut vectors| vectors.remove(0))
            .map_err(|e| format!("embed failed: {e}"));
        let _ = job
            .tx_give_embedding_back_to_caller_that_is_waiting_for_it
            .send(result);
    }
}
