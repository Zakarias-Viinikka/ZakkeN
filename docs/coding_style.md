# Coding style

The canonical copy of this lives in the human's own prompt storage, not
in the repo. This copy was pasted in on 2026-11-29 and may be stale:
something small may be missing, or a detail may be slightly wrong. If a
rule here conflicts with how the code is actually written, ask.

## vocab

**handle** — "this is how you communicate with the actual thing". `router_handle` means "this is the handle to the router", so you call `router_handle.do_something()`, and the handle does the rxtx stuff or whatever is required to communicate with the actual router.

**wrapper** — similar to handle. If there is code that "does something", then `something_doer_wrapper` means "this is what the caller interacts with to abstract away the internals for doing something".

**core** — don't want code inside `lib.rs` or `mod.rs`. If there is no good description for the code, call it `core.rs` and `pub mod` and `pub use` it in `lib.rs` or `mod.rs`.

**main** — the universal word for "this is the entry point for x". If all the db setup is in one file, a good name for that file is `db_main.rs`.

**shared** — if something is shared across multiple things (multiple things own it), prefix it with `shared_`. `shared_list` means "a list that doesn't have a single owner".

**guard** — "do something under certain conditions for important reasons". XGuard sits in front of X. It checks the condition. If the condition holds, X happens. If not, the guard does something else instead — usually refuses or redirects — because the reason matters.

The name says what the guard is related to, not what the condition is. `SetupGuard` is a bad name that's good: if you know setup means MainSetup, then `MainSetupGuard` means "this guard checks for something important related to MainSetup". The condition and what happens on failure live in the code.

**component** — logic tied to ui. A leptos component is self-explanatory. In egui it basically means a file with a method that resembles what a leptos component is; pseudocode draw(component::main_page).

**ops** — operations driven by x. mail_ops would mean "mail needs to drive operations for some reason, they are here." The word decides what it means together with the prefix, so it's never vague. If data drives the ops and the ui forwards, the ops file is data_ops and the ui side gets a name that says it's the entry point — data_ops_main — using main the way the vocab already does.

**actions**  — action is similar to ops. the difference is that the word it's tied to instead means "actions about x". so db_actions means methods that do db stuff, but the db doesn't drive them. "db_actions_for_drift" means it holds methods that do db stuff specifically for 'drift'"

**internals** — the code that actually does the thing, seen from inside. Same axis as "caller pov vs internals pov" in the vocab, now as a suffix. It's about pov, not pub/private. db_internals is the code that does the db operations, as opposed to the file that routes to them. Stacks with other vocab: db_wrapper_internals is the helper/abstraction for the implementation details — it takes the parameters handed to db_wrapper.do_x(parameters) and figures out the details.

**executor** — see "executor" section below.

**install** — sets up an Effect in the current reactive scope. Call once; it lives until the scope is dropped. `install_auto_connect(handle)` means "set up the auto-connect Effect here." in general it's a bad word thought because it rarely explains what happens if you don't install said thing

**facade** — facade is a wrapper around a wrapper. z_db is a db library i have where the caller interacts with z_db::android_wrapper, but they might want to put their own wrapper around it. in that case it's called db_facade. a wrapper around the wrapper

**builder** — implies there's another method that expects what the builder produces. freeze_doc_builder builds the input freeze_doc takes. If nothing expects the output, it's not a builder — just a function.

**state** — SPECIFICALLY refers to how data moves throughout an app.

**bbox/blackbox** —  code i have personally not reviewed at all. could contain major issues, but don't assume it does. interacting with a blackbox means i'm either in two states: either trying to convert it to not being a blackbox, or i'm asking ai to change feature of blackbox which means that the AI should inform me if a feature i'm requesting potentially requires refactoring or modifying the underlying structure. the refactoring and modifying should not be considered a cost as it is more important the blackbox remains maintainable over implementing a feature quickly

## caller/client pov

"caller/client pov" isn't a name used in code, but it might show up in docs or comments.

Caller/client pov and internals are completely separate things. Not one thing with hidden parts — separate ways of viewing the same code.

The caller's pov is minimal. It calls `db_handle.do_db_thing()`. That's the whole thing. It doesn't matter to the caller what the handle does inside — whether it holds a tx/rx to the db_wrapper, or a tx/rx to a queue that the wrapper/executor interacts with. To the caller, none of that exists.

When reasoning about a piece of code, it matters which side is meant. Caller pov or internal pov.

## owner + handle

When multiple things want to use something but none of them actually owns it, you split it into an owner and a handle. The owner is a task that holds the real thing. The handle is what everyone else carries around — cheap to clone, passable anywhere, and it lets the caller do things to the real thing without ever touching it directly. The caller's pov is only the handle. What's inside — the channels, the state, the task — is entirely below their awareness.

Main never touches channels. Channels are made inside the constructor, not in main. Main sees only handles. Main makes clear what's happening; actual usage hides internals.

The queue crate doesn't know about the db. That separation of concern matters. The executor is a separate thing, spawned from main with its own handle to the queue — a different kind of handle, one that pulls instead of pushes.

The constructor returns however many handles are needed. One for callers, one for the executor, more if the thing has more than one consumer side. In a real project I've had a constructor return 4 handles.

Channels are the default mechanism for the split. They express "no ownership here, just one thing talking to another", and they sidestep messy async ownership in Rust.

Convention: the constructor is `spawn_task_and_get_handles()` instead of `::new()`, because it tells you what it does — it spawns the owner task and returns the handles. `::new()` hides that.

~~~~
main pov:
  (caller_handle, executor_handle) = spawn_task_and_get_handles()
  spawn executor(executor_handle, db)
  rest_of_program_main(caller_handle)

queue internals pov:
  spawn_task_and_get_handles():
    (push_tx, push_rx) = channel()
    (pull_tx, pull_rx) = channel()
    spawn task_that_owns_the_queue(push_rx, pull_tx)
    return (CallerHandle(push_tx), ExecutorHandle(pull_rx))

handle internals pov:
  pub struct CallerHandle {
    push_tx: mpsc::UnboundedSender<Job>,
  }

  impl CallerHandle {
    pub fn push(&self, job: Job) { self.push_tx.send(job) }
  }

  pub struct ExecutorHandle {
    pull_rx: mpsc::UnboundedReceiver<Job>,
  }

executor pov:
  spawn executor(executor_handle, db):
    loop:
      job = executor_handle.pull_rx.recv()
      run job against db
~~~~

## executor

Executing has been split from something, so ownership isn't one thing anymore.

An executor is a wrapper that requires extra steps from the caller. In cqrs, you gotta build, then you can execute. You can't just execute.

It's a wrapper that's been overcomplicated but for a reason. The other half could be preparing, or a security check, or anything — the point is doing got separated out.

Nothing enforces the split. The name is the signal: somewhere in the code, there exists a helper for generating what the executor expects. Like `db_executor(db_guard.retrieve_permission)` — the guard produces what the executor needs, and the executor doesn't do the checking itself.

## rxtx

AI sucks at names, but it's okay at long names. I love long names.

For rxtx there's a naming rule. The prefix `tx_` or `rx_` is important — it says which direction. The rest of the name is a full sentence: what crosses the channel, and who is on the receiving end. The name has to make it clear: "this handle is so that X can do Y". You shouldn't have to read code to understand what using it does.

Bad: `letters_tx`, `reconnect_rx`. Good: `tx_give_love_letter_that_came_from_server_to_task_that_processes_it`.

## lib.rs and mod.rs

`lib.rs` and `mod.rs` are plumbing only. `pub mod`, `pub use`, `use`, nothing else. Real code goes in a named file next to them, and `lib.rs` / `mod.rs` points at it.

If the code doesn't have a good name, it goes in `core.rs` (see vocab).

## complex_state/

When a signal (or any state) is created in one place and touched by many others, and you can only look at one file at a time, you can't infer "does anyone do X to this" or "what happens if I do Y".

Convention: a folder called `complex_state/` holds one file per such thing. The file *is* that thing's meeting place — everyone who touches it finds it there.

Default mechanism: one global getter and one global setter per thing. Name them with the `plexget_` / `plexset_` prefix so a call site instantly says "I'm touching complex state". Don't build more machinery than that unless something actually needs it.

What changes is the mechanism. In Leptos, signals have subscribe-and-notify built in, so touching the signal directly is right. In a CLI or server there's nothing reactive, so it's owner + handle + rxtx. Same concept, different mechanism. The default is still the getter/setter pair; only the mechanism inside changes.

What stays the same: the file per thing, in `complex_state/`, and its doc comment as the map. Every place that touches it: literal path from crate root, why it modifies, when it modifies. Same shape as the naming rules — what would break if this writer didn't exist, why it exists, from a caller pov what do you need to know.

The "enforcing" of this convention is just: make sure the doc comment doesn't lie about who gets and who sets. Nothing else checks it.

## naming examples

### receive.rs → main_for_receiving_spontaneous_love_letters_from_server.rs

`receive` is a terrible name.

`main` is a word that explains a lot, and it's really powerful here. It basically means you can understand what the thing is without seeing the internals. It doesn't matter if it actually handles it directly or has helpers internally.

It's "main for receiving letters from server". If I made the name myself I'd make it a bit shorter but still long. `main_for_receiving_spontaneous_love_letters_from_server` is essentially the kind of name I'd like AI to produce.

### kick_send.rs → main_send_unsent_love_letters.rs

Internally, the method is just a doorbell. It sends `()` on a channel. The actual sending happens in another file, `send.rs`, which is a task that reads unsent rows and pushes them to the server.

But the caller doesn't know any of that. From the caller's pov, calling this means "I want unsent love letters to be sent." That's the whole deal as far as the caller knows.

Whether it's the actual main method or just a doorbell doesn't matter. `main` is correct because it names the caller's action, so it should be used.

Internals only matter if you need to change internals. At that point you look at the code.

Caller pov names should follow the "caller pov is different from internals pov" guideline. This is that guideline applied.

### send.rs → send_unsent_love_letters_to_server_if_there_are_any.rs

This file is the sender. It's a task that reads unsent rows and pushes them to the server. That's what `main_send_unsent_love_letters` (formerly `kick_send`) rings the bell for.

This one is internal pov, so the name explains the internals directly. It isn't hard to name — a good name is just `send_unsent_love_letters_to_server_if_there_are_any`. Long is fine. It makes it very clear, nothing ambiguous.

### identity.rs → main_for_login_and_registration.rs

This file handles register and login. Picking a name at first run, logging in on reconnect, and what happens when the server says the name is already taken or doesn't exist. It's the entry point for "get this client identified to the server".

Same `main` pattern as `receive`. From the caller's pov, calling into this means "do login/registration things". Whether it handles them directly or has helpers inside doesn't matter.

### folder server_link/ → owner_of_interacting_with_server/

`server_link` is ambiguous. Link could mean anything. This folder owns all the logic related to interacting with the server: opening the socket, registering/logging in the name, sending local changes, receiving remote changes, bootstrapping, and the two-tab guard.

`owner` fits. It's a folder name and the folder owns all the server-interaction logic. From the caller's pov, if you're in this folder, you're interacting with the server. Nothing else in the app talks to the server.

`core.rs` inside it stays `core.rs`. Core is to a folder what `main.rs` is to a crate — the entry point file. It's a convention, not a description.

### merge.rs → main_for_applying_love_letter_from_server_to_app.rs

Takes one love letter and applies it locally. Merges the snapshot into yrs, reconciles the local db mirror, and refreshes the open page if the letter targeted it. If the letter targets a page that isn't open, it just writes to the db.

It isn't "merge with active page" — the active page is only one case. The full job is applying the letter to the app. `main` for that.

### turn_server_on_when_started → main_for_powering_the_server_when_the_user_starts_it

`turn_server_on_when_started` names the mechanism. Internally it does call `turn_on_server()`. But the file exists because the user pressed Start server and something has to handle that. The caller doesn't know or care that the mechanism is a channel send.

`main_for_powering_the_server_when_the_user_starts_it` names the caller's action. The user started the server, this file handles it. Same `main` pattern as the others.

## file order

The main entry method for a file goes at the top. Helpers and abstractions go at the bottom.

The main entry method is the one callers reach for first. For a component file, it's the component that's called from outside. For a logic file, it's the function the rest of the codebase calls to do this file's thing. Everything else — helper functions, private components, support types — sits below it.
