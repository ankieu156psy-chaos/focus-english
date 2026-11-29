mod app_state;
mod blocker;

use app_state::{
    format_mm_ss, inspect_delta_json, load_text_file, now_epoch_seconds, save_text_file,
    FocusWorkspace, TimerStatus,
};
use blocker::default_distractions;
use eframe::egui;
use std::path::Path;
use std::time::{Duration, Instant};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Tab {
    FocusTasks,
    VocabReview,
    Blocker,
    DeltaSync,
}

struct Banner {
    is_error: bool,
    message: String,
}

struct FocusApp {
    workspace: Result<FocusWorkspace, String>,
    blocker: blocker::Blocker,
    started_at: Instant,
    active_tab: Tab,
    always_on_top: bool,
    banner: Option<Banner>,

    // Task chunk inputs
    goal_input: String,
    step_input: String,
    step_duration_minutes: i32,
    free_focus_minutes: i32,

    // Vocabulary inputs & flashcard state
    vocab_word: String,
    vocab_phonetic: String,
    vocab_meaning: String,
    vocab_example: String,
    vocab_card_idx: usize,
    show_meaning: bool,
    always_reveal: bool,

    // Blocker UI input
    new_distraction_keyword: String,

    // Delta Sync UI state
    delta_json: String,
    delta_file_path: String,
    delta_summary: Option<String>,
}

impl FocusApp {
    fn new() -> Self {
        let workspace = FocusWorkspace::open_default();
        let initial_banner = workspace.as_ref().err().map(|err| Banner {
            is_error: true,
            message: err.clone(),
        });
        Self {
            workspace,
            blocker: blocker::Blocker::new(true),
            started_at: Instant::now(),
            active_tab: Tab::FocusTasks,
            always_on_top: true,
            banner: initial_banner,
            goal_input: String::new(),
            step_input: String::new(),
            step_duration_minutes: 15,
            free_focus_minutes: app_state::DEFAULT_FOCUS_MINUTES,
            vocab_word: String::new(),
            vocab_phonetic: String::new(),
            vocab_meaning: String::new(),
            vocab_example: String::new(),
            vocab_card_idx: 0,
            show_meaning: false,
            always_reveal: false,
            new_distraction_keyword: String::new(),
            delta_json: String::new(),
            delta_file_path: "focus_delta_sync.json".to_owned(),
            delta_summary: None,
        }
    }

    fn set_ok(&mut self, msg: impl Into<String>) {
        self.banner = Some(Banner {
            is_error: false,
            message: msg.into(),
        });
    }

    fn set_err(&mut self, msg: impl Into<String>) {
        self.banner = Some(Banner {
            is_error: true,
            message: msg.into(),
        });
    }

    fn now_ms(&self) -> u64 {
        self.started_at.elapsed().as_millis() as u64
    }

    fn tick_background(&mut self, ctx: &egui::Context) {
        let now_ms = self.now_ms();
        let _ = self.blocker.poll(now_ms);

        let mut auto_completed_msg: Option<Result<String, String>> = None;
        if let Ok(ws) = self.workspace.as_mut() {
            if ws.timer.should_auto_complete(now_ms) {
                let now_ts = now_epoch_seconds();
                auto_completed_msg = Some(ws.complete_timer_session(now_ms, now_ts, true).map(
                    |session| {
                        format!(
                            "Focus session complete ({}s logged).",
                            session.duration_seconds
                        )
                    },
                ));
            }
        }
        if let Some(res) = auto_completed_msg {
            match res {
                Ok(msg) => self.set_ok(msg),
                Err(err) => self.set_err(err),
            }
        }

        let is_running = self
            .workspace
            .as_ref()
            .map(|ws| ws.timer.status() == TimerStatus::Running)
            .unwrap_or(false);
        if is_running || self.blocker.is_enabled() {
            ctx.request_repaint_after(Duration::from_millis(500));
        }
    }

    fn render_header(&mut self, ui: &mut egui::Ui, ctx: &egui::Context) {
        ui.horizontal(|ui| {
            ui.heading("Focus English");
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                if ui.button("Refresh").clicked() {
                    let now_ts = now_epoch_seconds();
                    let res = match self.workspace.as_mut() {
                        Ok(ws) => ws.refresh(now_ts),
                        Err(e) => Err(e.clone()),
                    };
                    match res {
                        Ok(()) => self.set_ok("Refreshed due vocab and pending tasks."),
                        Err(e) => self.set_err(e),
                    }
                }
                if ui
                    .checkbox(&mut self.always_on_top, "Always on top")
                    .changed()
                {
                    let level = if self.always_on_top {
                        egui::WindowLevel::AlwaysOnTop
                    } else {
                        egui::WindowLevel::Normal
                    };
                    ctx.send_viewport_cmd(egui::ViewportCommand::WindowLevel(level));
                }
            });
        });

        self.render_blocker_strip(ui);
        self.render_focus_strip(ui);

        if let Some(banner) = &self.banner {
            let color = if banner.is_error {
                egui::Color32::from_rgb(220, 75, 75)
            } else {
                egui::Color32::from_rgb(55, 175, 110)
            };
            let msg = banner.message.clone();
            let mut dismiss = false;
            egui::Frame::none()
                .fill(color.linear_multiply(0.14))
                .rounding(4.0)
                .inner_margin(egui::Margin::symmetric(8.0, 5.0))
                .show(ui, |ui| {
                    ui.horizontal(|ui| {
                        ui.colored_label(color, &msg);
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui.small_button("×").clicked() {
                                dismiss = true;
                            }
                        });
                    });
                });
            if dismiss {
                self.banner = None;
            }
        }

        ui.add_space(4.0);
        let due_count = self
            .workspace
            .as_ref()
            .map(|ws| ws.due_vocab.len())
            .unwrap_or(0);
        let pending_count = self
            .workspace
            .as_ref()
            .map(|ws| ws.pending_tasks.len())
            .unwrap_or(0);
        ui.horizontal_wrapped(|ui| {
            ui.selectable_value(
                &mut self.active_tab,
                Tab::FocusTasks,
                format!("Focus & Tasks ({pending_count})"),
            );
            ui.selectable_value(
                &mut self.active_tab,
                Tab::VocabReview,
                format!("Vocab Review ({due_count})"),
            );
            ui.selectable_value(&mut self.active_tab, Tab::Blocker, "Blocker");
            ui.selectable_value(&mut self.active_tab, Tab::DeltaSync, "Delta Sync");
        });
        ui.separator();
    }

    fn render_blocker_strip(&mut self, ui: &mut egui::Ui) {
        ui.horizontal_wrapped(|ui| {
            let mut enabled = self.blocker.is_enabled();
            if ui.checkbox(&mut enabled, "Blocker").changed() {
                self.blocker.set_enabled(enabled);
            }
            if let Some(warning) = self.blocker.last_warning() {
                ui.colored_label(egui::Color32::from_rgb(235, 95, 70), warning);
            } else if enabled {
                ui.colored_label(
                    egui::Color32::from_rgb(70, 175, 115),
                    format!(
                        "Shield ON (2s poll · {} minimized)",
                        self.blocker.minimized_count()
                    ),
                );
            } else {
                ui.weak("Shield paused");
            }
        });
    }

    fn render_focus_strip(&mut self, ui: &mut egui::Ui) {
        let now_ms = self.now_ms();
        let mut feedback: Option<Result<String, String>> = None;

        if let Ok(ws) = self.workspace.as_mut() {
            let remaining = ws.timer.remaining_seconds(now_ms);
            let progress = ws.timer.progress(now_ms);
            let status = ws.timer.status();
            let label = ws
                .timer
                .active_task_title()
                .map(|t| format!("Task: {t}"))
                .unwrap_or_else(|| "Free Focus".to_owned());

            egui::Frame::group(ui.style())
                .inner_margin(egui::Margin::symmetric(8.0, 6.0))
                .show(ui, |ui| {
                    ui.horizontal(|ui| {
                        ui.strong(format_mm_ss(remaining));
                        ui.label(label);
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            let mut action: Option<bool> = None;
                            if status == TimerStatus::Running {
                                if ui.small_button("Complete").clicked() {
                                    action = Some(true);
                                }
                                if ui.small_button("Pause").clicked() {
                                    ws.timer.pause(now_ms);
                                }
                            } else if status == TimerStatus::Paused {
                                if ui.small_button("Complete").clicked() {
                                    action = Some(true);
                                }
                                if ui.small_button("Resume").clicked() {
                                    ws.timer.start(now_ms, now_epoch_seconds());
                                }
                            } else if ui.small_button("Start").clicked() {
                                ws.timer.start(now_ms, now_epoch_seconds());
                            }
                            if let Some(completed) = action {
                                feedback = Some(
                                    ws.complete_timer_session(
                                        now_ms,
                                        now_epoch_seconds(),
                                        completed,
                                    )
                                    .map(|s| {
                                        format!("Focus session logged ({}s).", s.duration_seconds)
                                    }),
                                );
                            }
                        });
                    });
                    ui.add(egui::ProgressBar::new(progress).desired_height(4.0));
                });
        }

        if let Some(res) = feedback {
            match res {
                Ok(msg) => self.set_ok(msg),
                Err(err) => self.set_err(err),
            }
        }
    }

    fn render_focus_tasks_tab(&mut self, ui: &mut egui::Ui) {
        let now_ms = self.now_ms();
        let mut feedback: Option<Result<String, String>> = None;

        {
            let Ok(ws) = self.workspace.as_mut() else {
                ui.colored_label(
                    egui::Color32::RED,
                    "Database unavailable. Check permissions for focus.sqlite.",
                );
                return;
            };

            egui::Frame::group(ui.style()).show(ui, |ui| {
                ui.heading("Focus Timer");
                if let (Some(goal), Some(step)) =
                    (ws.timer.active_goal_title(), ws.timer.active_task_title())
                {
                    ui.label(format!("Goal: {goal}"));
                    ui.strong(format!("Active step: {step}"));
                } else {
                    ui.label("Free focus session (select a micro-task below to bind one).");
                    if ws.timer.status() == TimerStatus::Idle {
                        ui.horizontal(|ui| {
                            ui.label("Duration (min):");
                            if ui
                                .add(
                                    egui::DragValue::new(&mut self.free_focus_minutes)
                                        .clamp_range(1..=1440),
                                )
                                .changed()
                            {
                                ws.timer.set_free_minutes(self.free_focus_minutes);
                            }
                            for preset in [5, 15, 25] {
                                if ui.small_button(format!("{preset}m")).clicked() {
                                    self.free_focus_minutes = preset;
                                    ws.timer.set_free_minutes(preset);
                                }
                            }
                        });
                    }
                }

                let remaining = ws.timer.remaining_seconds(now_ms);
                let target = ws.timer.total_seconds();
                ui.add_space(4.0);
                ui.horizontal(|ui| {
                    ui.heading(format!(
                        "{} / {}",
                        format_mm_ss(remaining),
                        format_mm_ss(target)
                    ));
                    ui.add(egui::ProgressBar::new(ws.timer.progress(now_ms)).show_percentage());
                });

                ui.horizontal_wrapped(|ui| match ws.timer.status() {
                    TimerStatus::Idle => {
                        if ui.button("Start Focus").clicked() {
                            ws.timer.start(now_ms, now_epoch_seconds());
                        }
                        if ws.timer.active_task_id().is_some() && ui.button("Unbind").clicked() {
                            ws.timer.clear_task();
                        }
                    }
                    TimerStatus::Running => {
                        if ui.button("Pause").clicked() {
                            ws.timer.pause(now_ms);
                        }
                        if ui.button("Complete & Log").clicked() {
                            feedback = Some(
                                ws.complete_timer_session(now_ms, now_epoch_seconds(), true)
                                    .map(|s| {
                                        format!(
                                            "Completed & logged {}s session.",
                                            s.duration_seconds
                                        )
                                    }),
                            );
                        }
                        if ui.button("Stop (Incomplete)").clicked() {
                            feedback = Some(
                                ws.complete_timer_session(now_ms, now_epoch_seconds(), false)
                                    .map(|s| {
                                        format!(
                                            "Stopped & logged {}s incomplete session.",
                                            s.duration_seconds
                                        )
                                    }),
                            );
                        }
                    }
                    TimerStatus::Paused => {
                        if ui.button("Resume").clicked() {
                            ws.timer.start(now_ms, now_epoch_seconds());
                        }
                        if ui.button("Complete & Log").clicked() {
                            feedback = Some(
                                ws.complete_timer_session(now_ms, now_epoch_seconds(), true)
                                    .map(|s| {
                                        format!(
                                            "Completed & logged {}s session.",
                                            s.duration_seconds
                                        )
                                    }),
                            );
                        }
                        if ui.button("Stop (Incomplete)").clicked() {
                            feedback = Some(
                                ws.complete_timer_session(now_ms, now_epoch_seconds(), false)
                                    .map(|s| {
                                        format!(
                                            "Stopped & logged {}s incomplete session.",
                                            s.duration_seconds
                                        )
                                    }),
                            );
                        }
                        if ui.button("Reset").clicked() {
                            ws.timer.reset();
                        }
                    }
                });
            });

            ui.add_space(6.0);
            egui::Frame::group(ui.style()).show(ui, |ui| {
                ui.heading("Add Micro-Task Chunk");
                ui.horizontal(|ui| {
                    ui.label("Goal:");
                    ui.add(
                        egui::TextEdit::singleline(&mut self.goal_input)
                            .hint_text("e.g. Finish IELTS reading"),
                    );
                });
                ui.horizontal(|ui| {
                    ui.label("Step:");
                    ui.add(
                        egui::TextEdit::singleline(&mut self.step_input)
                            .hint_text("e.g. Summarize paragraph 1 (5m)"),
                    );
                });
                ui.horizontal(|ui| {
                    ui.label("Minutes:");
                    ui.add(
                        egui::DragValue::new(&mut self.step_duration_minutes).clamp_range(1..=1440),
                    );
                    for preset in [5, 10, 15, 25] {
                        if ui.small_button(format!("{preset}m")).clicked() {
                            self.step_duration_minutes = preset;
                        }
                    }
                    if ui.button("Add Task").clicked() {
                        let now_ts = now_epoch_seconds();
                        match ws.add_task(
                            &self.goal_input,
                            &self.step_input,
                            self.step_duration_minutes,
                            now_ts,
                        ) {
                            Ok(added) => {
                                self.step_input.clear();
                                feedback = Some(Ok(format!(
                                    "Added micro-task '{}' ({} min).",
                                    added.step_title, added.duration_minutes
                                )));
                            }
                            Err(e) => feedback = Some(Err(e)),
                        }
                    }
                });
            });

            ui.add_space(6.0);
            ui.heading(format!("Pending Tasks ({})", ws.pending_tasks.len()));
            if ws.pending_tasks.is_empty() {
                ui.weak("No pending tasks. Break a big goal into a 5-15 min step above.");
            } else {
                let tasks = ws.pending_tasks.clone();
                let active_id = ws.timer.active_task_id().map(str::to_owned);
                egui::ScrollArea::vertical()
                    .max_height(210.0)
                    .show(ui, |ui| {
                        for task in &tasks {
                            let is_active = active_id.as_deref() == Some(task.id.as_str());
                            egui::Frame::group(ui.style())
                                .fill(if is_active {
                                    ui.visuals().selection.bg_fill.linear_multiply(0.35)
                                } else {
                                    egui::Color32::TRANSPARENT
                                })
                                .show(ui, |ui| {
                                    ui.horizontal(|ui| {
                                        ui.vertical(|ui| {
                                            ui.strong(&task.step_title);
                                            ui.small(format!(
                                                "{} · {} min",
                                                task.parent_goal, task.duration_minutes
                                            ));
                                        });
                                        ui.with_layout(
                                            egui::Layout::right_to_left(egui::Align::Center),
                                            |ui| {
                                                if ui.small_button("Done").clicked() {
                                                    let title = task.step_title.clone();
                                                    feedback = Some(
                                                        ws.complete_task_direct(
                                                            &task.id,
                                                            now_epoch_seconds(),
                                                        )
                                                        .map(|()| format!("Completed '{title}'.")),
                                                    );
                                                }
                                                let btn =
                                                    if is_active { "Selected" } else { "Focus" };
                                                if ui.small_button(btn).clicked() {
                                                    ws.timer.select_task(task);
                                                    feedback = Some(Ok(format!(
                                                        "Selected '{}' ({} min).",
                                                        task.step_title, task.duration_minutes
                                                    )));
                                                }
                                            },
                                        );
                                    });
                                });
                        }
                    });
            }
        }

        if let Some(res) = feedback {
            match res {
                Ok(msg) => self.set_ok(msg),
                Err(err) => self.set_err(err),
            }
        }
    }

    fn render_vocab_tab(&mut self, ui: &mut egui::Ui) {
        let mut feedback: Option<Result<String, String>> = None;

        {
            let Ok(ws) = self.workspace.as_mut() else {
                ui.colored_label(egui::Color32::RED, "Database unavailable.");
                return;
            };

            ui.horizontal(|ui| {
                ui.heading(format!("Due Vocabulary ({})", ws.due_vocab.len()));
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    ui.checkbox(&mut self.always_reveal, "Always reveal");
                });
            });

            if ws.due_vocab.is_empty() {
                egui::Frame::group(ui.style()).show(ui, |ui| {
                    ui.label("No vocabulary due right now. Add new words below!");
                });
            } else {
                let len = ws.due_vocab.len();
                if self.vocab_card_idx >= len {
                    self.vocab_card_idx = 0;
                }
                let card = ws.due_vocab[self.vocab_card_idx].clone();

                egui::Frame::group(ui.style()).show(ui, |ui| {
                    ui.horizontal(|ui| {
                        ui.small(format!("Card {} of {}", self.vocab_card_idx + 1, len));
                        ui.small(format!("· Interval: {}d", card.interval_days));
                        if len > 1 {
                            ui.with_layout(
                                egui::Layout::right_to_left(egui::Align::Center),
                                |ui| {
                                    if ui.small_button("Next >").clicked() {
                                        self.vocab_card_idx = (self.vocab_card_idx + 1) % len;
                                        self.show_meaning = false;
                                    }
                                    if ui.small_button("< Prev").clicked() {
                                        self.vocab_card_idx = (self.vocab_card_idx + len - 1) % len;
                                        self.show_meaning = false;
                                    }
                                },
                            );
                        }
                    });

                    ui.add_space(4.0);
                    ui.heading(&card.word);
                    if !card.phonetic.is_empty() {
                        ui.weak(&card.phonetic);
                    }
                    ui.add_space(4.0);

                    if self.show_meaning || self.always_reveal {
                        ui.strong(&card.meaning);
                        if !card.example.is_empty() {
                            ui.italics_or_weak(&card.example);
                        }
                        if !self.always_reveal && ui.small_button("Hide Answer").clicked() {
                            self.show_meaning = false;
                        }
                    } else if ui.button("Reveal Meaning").clicked() {
                        self.show_meaning = true;
                    }

                    ui.add_space(6.0);
                    ui.horizontal(|ui| {
                        ui.label("Rate recall:");
                        for (quality, label) in [
                            (1u8, "1 Again"),
                            (3, "3 Hard"),
                            (4, "4 Good"),
                            (5, "5 Easy"),
                        ] {
                            if ui.button(label).clicked() {
                                let now_ts = now_epoch_seconds();
                                feedback = Some(ws.review_vocab(&card.id, quality, now_ts).map(
                                    |updated| {
                                        self.show_meaning = false;
                                        format!(
                                            "Reviewed '{}' (q={quality}) -> next in {}d.",
                                            updated.word, updated.interval_days
                                        )
                                    },
                                ));
                            }
                        }
                    });
                });

                if ws.due_vocab.len() > 1 {
                    ui.add_space(4.0);
                    ui.small("Due queue:");
                    egui::ScrollArea::vertical()
                        .max_height(88.0)
                        .show(ui, |ui| {
                            for (idx, item) in ws.due_vocab.iter().enumerate() {
                                let selected = idx == self.vocab_card_idx;
                                let text = if item.phonetic.is_empty() {
                                    format!("{} — {}", item.word, item.meaning)
                                } else {
                                    format!("{} [{}] — {}", item.word, item.phonetic, item.meaning)
                                };
                                if ui.selectable_label(selected, text).clicked() {
                                    self.vocab_card_idx = idx;
                                    self.show_meaning = false;
                                }
                            }
                        });
                }
            }

            ui.add_space(8.0);
            egui::Frame::group(ui.style()).show(ui, |ui| {
                ui.heading("Add Vocabulary");
                egui::Grid::new("add_vocab_grid")
                    .num_columns(2)
                    .spacing([8.0, 4.0])
                    .show(ui, |ui| {
                        ui.label("Word *");
                        ui.add(
                            egui::TextEdit::singleline(&mut self.vocab_word)
                                .hint_text("e.g. momentum"),
                        );
                        ui.end_row();

                        ui.label("Phonetic");
                        ui.add(
                            egui::TextEdit::singleline(&mut self.vocab_phonetic)
                                .hint_text("e.g. /məʊˈmentəm/"),
                        );
                        ui.end_row();

                        ui.label("Meaning *");
                        ui.add(
                            egui::TextEdit::singleline(&mut self.vocab_meaning)
                                .hint_text("e.g. đà tiến triển"),
                        );
                        ui.end_row();

                        ui.label("Example");
                        ui.add(
                            egui::TextEdit::singleline(&mut self.vocab_example)
                                .hint_text("e.g. Build momentum with a 5-minute step."),
                        );
                        ui.end_row();
                    });

                if ui.button("Add to SRS Deck").clicked() {
                    let now_ts = now_epoch_seconds();
                    match ws.add_vocab(
                        &self.vocab_word,
                        &self.vocab_phonetic,
                        &self.vocab_meaning,
                        &self.vocab_example,
                        now_ts,
                    ) {
                        Ok(added) => {
                            self.vocab_word.clear();
                            self.vocab_phonetic.clear();
                            self.vocab_meaning.clear();
                            self.vocab_example.clear();
                            feedback =
                                Some(Ok(format!("Added '{}' to due vocabulary.", added.word)));
                        }
                        Err(e) => feedback = Some(Err(e)),
                    }
                }
            });
        }

        if let Some(res) = feedback {
            match res {
                Ok(msg) => self.set_ok(msg),
                Err(err) => self.set_err(err),
            }
        }
    }

    fn render_blocker_tab(&mut self, ui: &mut egui::Ui) {
        ui.heading("Distraction Blocker");
        let mut enabled = self.blocker.is_enabled();
        if ui
            .checkbox(
                &mut enabled,
                "Auto-minimize distracting foreground windows (<= 1 poll / 2s)",
            )
            .changed()
        {
            self.blocker.set_enabled(enabled);
        }

        egui::Frame::group(ui.style()).show(ui, |ui| {
            ui.label(format!(
                "Status: {}",
                if self.blocker.is_enabled() {
                    "Active"
                } else {
                    "Paused"
                }
            ));
            ui.label(format!(
                "Minimized distractions this session: {}",
                self.blocker.minimized_count()
            ));
            if let Some(warning) = self.blocker.last_warning() {
                ui.colored_label(egui::Color32::from_rgb(235, 95, 70), warning);
            }
            if let Some(evt) = self.blocker.last_event().cloned() {
                ui.small(format!(
                    "Last match: '{}' in window \"{}\"{}",
                    evt.app_name,
                    evt.window_title,
                    if evt.minimized { " (minimized)" } else { "" }
                ));
                if ui.small_button("Clear Warning History").clicked() {
                    self.blocker.clear_warning();
                }
            } else {
                ui.weak("No distractions triggered yet.");
            }
        });

        ui.add_space(6.0);
        egui::Frame::group(ui.style()).show(ui, |ui| {
            ui.heading("Blocked Window Keywords");
            ui.horizontal(|ui| {
                ui.add(
                    egui::TextEdit::singleline(&mut self.new_distraction_keyword)
                        .hint_text("e.g. youtube, reddit, discord"),
                );
                if ui.button("Add Keyword").clicked() {
                    if self.blocker.add_distraction(&self.new_distraction_keyword) {
                        let kw = self.new_distraction_keyword.trim().to_ascii_lowercase();
                        self.new_distraction_keyword.clear();
                        self.set_ok(format!("Added blocker keyword '{kw}'."));
                    } else {
                        self.set_err("Keyword is empty or already exists.");
                    }
                }
                if ui.button("Reset Defaults").clicked() {
                    let was_enabled = self.blocker.is_enabled();
                    self.blocker = blocker::Blocker::new(was_enabled);
                    let _ = default_distractions();
                    self.set_ok("Restored default distraction list.");
                }
            });

            ui.add_space(4.0);
            let keywords = self.blocker.distractions().to_vec();
            let mut to_remove: Option<String> = None;
            ui.horizontal_wrapped(|ui| {
                for kw in &keywords {
                    if ui.small_button(format!("{kw} ×")).clicked() {
                        to_remove = Some(kw.clone());
                    }
                }
            });
            if let Some(kw) = to_remove {
                self.blocker.remove_distraction(&kw);
            }
        });
    }

    fn render_delta_sync_tab(&mut self, ui: &mut egui::Ui, ctx: &egui::Context) {
        let mut feedback: Option<Result<String, String>> = None;
        let mut copy_payload: Option<String> = None;

        {
            let Ok(ws) = self.workspace.as_mut() else {
                ui.colored_label(egui::Color32::RED, "Database unavailable.");
                return;
            };

            ui.heading("Delta Sync Bridge (Windows <-> Android)");
            ui.small(
                "Uses CoreEngine::get_unsynced_changes & apply_remote_changes (Section 1 JSON).",
            );
            ui.add_space(4.0);

            egui::Frame::group(ui.style()).show(ui, |ui| {
                ui.horizontal_wrapped(|ui| {
                    ui.label(format!("Last sync ts: {}", ws.last_sync_ts));
                    if ui.small_button("Reset ts = 0").clicked() {
                        feedback = Some(
                            ws.update_sync_cursor(0)
                                .map(|()| "Reset sync cursor to 0.".to_owned()),
                        );
                    }
                    if ui.small_button("Mark Now Synced").clicked() {
                        let now_ts = now_epoch_seconds();
                        feedback = Some(
                            ws.update_sync_cursor(now_ts)
                                .map(|()| format!("Updated last_sync_ts = {now_ts}.")),
                        );
                    }
                });

                ui.horizontal_wrapped(|ui| {
                    if ui.button("Export Unsynced").clicked() {
                        match ws.export_delta(ws.last_sync_ts) {
                            Ok(stats) => {
                                self.delta_json = stats.pretty_json;
                                self.delta_summary = Some(format!(
                                    "Exported since {}: {} vocabs, {} tasks, {} sessions",
                                    ws.last_sync_ts,
                                    stats.vocab_count,
                                    stats.task_count,
                                    stats.session_count
                                ));
                                feedback = Some(Ok("Exported unsynced Delta JSON.".to_owned()));
                            }
                            Err(e) => feedback = Some(Err(e)),
                        }
                    }
                    if ui.button("Export All (ts=0)").clicked() {
                        match ws.export_delta(0) {
                            Ok(stats) => {
                                self.delta_json = stats.pretty_json;
                                self.delta_summary = Some(format!(
                                    "Full export: {} vocabs, {} tasks, {} sessions",
                                    stats.vocab_count, stats.task_count, stats.session_count
                                ));
                                feedback = Some(Ok("Exported full Delta JSON.".to_owned()));
                            }
                            Err(e) => feedback = Some(Err(e)),
                        }
                    }
                    if ui.button("Copy JSON").clicked() {
                        if self.delta_json.trim().is_empty() {
                            feedback = Some(Err("Nothing to copy: JSON box is empty.".to_owned()));
                        } else {
                            copy_payload = Some(self.delta_json.clone());
                            feedback = Some(Ok("Copied Delta JSON to clipboard.".to_owned()));
                        }
                    }
                });
            });

            ui.add_space(4.0);
            egui::Frame::group(ui.style()).show(ui, |ui| {
                ui.horizontal(|ui| {
                    ui.label("File:");
                    ui.add(
                        egui::TextEdit::singleline(&mut self.delta_file_path)
                            .hint_text("focus_delta_sync.json"),
                    );
                });
                ui.horizontal(|ui| {
                    if ui.button("Save to File").clicked() {
                        if self.delta_json.trim().is_empty() {
                            feedback = Some(Err(
                                "Export or paste Delta JSON before saving to file.".to_owned(),
                            ));
                        } else {
                            let path = Path::new(self.delta_file_path.trim());
                            feedback = Some(
                                save_text_file(path, &self.delta_json)
                                    .map(|()| format!("Saved Delta JSON to {}.", path.display())),
                            );
                        }
                    }
                    if ui.button("Load from File").clicked() {
                        let path = Path::new(self.delta_file_path.trim());
                        match load_text_file(path) {
                            Ok(raw) => match inspect_delta_json(&raw) {
                                Ok(stats) => {
                                    self.delta_json = stats.pretty_json;
                                    self.delta_summary = Some(format!(
                                        "Loaded file: {} vocabs, {} tasks, {} sessions",
                                        stats.vocab_count, stats.task_count, stats.session_count
                                    ));
                                    feedback = Some(Ok(format!(
                                        "Loaded {} (click Apply Remote Delta to merge).",
                                        path.display()
                                    )));
                                }
                                Err(e) => {
                                    self.delta_json = raw;
                                    feedback = Some(Err(e));
                                }
                            },
                            Err(e) => feedback = Some(Err(e)),
                        }
                    }
                });
            });

            ui.add_space(4.0);
            if let Some(summary) = &self.delta_summary {
                ui.small(summary);
            }
            egui::ScrollArea::vertical()
                .max_height(175.0)
                .show(ui, |ui| {
                    ui.add_sized(
                        [ui.available_width(), 165.0],
                        egui::TextEdit::multiline(&mut self.delta_json)
                            .code_editor()
                            .hint_text("Paste Android Delta JSON here (Ctrl+V) or click Export..."),
                    );
                });

            ui.add_space(4.0);
            ui.horizontal(|ui| {
                if ui.button("Apply Remote Delta").clicked() {
                    let now_ts = now_epoch_seconds();
                    match ws.import_delta(&self.delta_json, now_ts) {
                        Ok(stats) => {
                            self.delta_summary = Some(format!(
                                "Merged: {} vocabs, {} tasks, {} sessions",
                                stats.vocab_count, stats.task_count, stats.session_count
                            ));
                            feedback = Some(Ok(format!(
                                "Applied remote delta ({} vocabs, {} tasks, {} sessions).",
                                stats.vocab_count, stats.task_count, stats.session_count
                            )));
                        }
                        Err(e) => feedback = Some(Err(e)),
                    }
                }
                if ui.button("Clear JSON").clicked() {
                    self.delta_json.clear();
                    self.delta_summary = None;
                }
            });
        }

        if let Some(payload) = copy_payload {
            ctx.copy_text(payload);
        }
        if let Some(res) = feedback {
            match res {
                Ok(msg) => self.set_ok(msg),
                Err(err) => self.set_err(err),
            }
        }
    }
}

trait UiTextExt {
    fn italics_or_weak(&mut self, text: &str);
}

impl UiTextExt for egui::Ui {
    fn italics_or_weak(&mut self, text: &str) {
        self.label(egui::RichText::new(text).italics().weak());
    }
}

impl eframe::App for FocusApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.tick_background(ctx);
        egui::CentralPanel::default().show(ctx, |ui| {
            self.render_header(ui, ctx);
            match self.active_tab {
                Tab::FocusTasks => self.render_focus_tasks_tab(ui),
                Tab::VocabReview => self.render_vocab_tab(ui),
                Tab::Blocker => self.render_blocker_tab(ui),
                Tab::DeltaSync => self.render_delta_sync_tab(ui, ctx),
            }
        });
    }
}

#[cfg(windows)]
fn configure_window(options: &mut eframe::NativeOptions) {
    options.viewport = egui::ViewportBuilder::default()
        .with_decorations(true)
        .with_always_on_top()
        .with_resizable(true)
        .with_inner_size([460.0, 640.0])
        .with_min_inner_size([380.0, 480.0]);
}

/// Applies WS_EX_TOOLWINDOW once eframe creates the native window.
///
/// eframe 0.27 does not expose the HWND through eframe::Frame, so the
/// helper resolves the window by the stable title used by run_native.
#[cfg(windows)]
fn apply_toolwindow_style() {
    use std::thread;
    use std::time::Duration;
    use windows::core::PCWSTR;
    use windows::Win32::UI::WindowsAndMessaging::{
        FindWindowW, GetWindowLongPtrW, SetWindowLongPtrW, GWL_EXSTYLE, WS_EX_TOOLWINDOW,
    };

    let title: Vec<u16> = blocker::OWN_WINDOW_TITLE
        .encode_utf16()
        .chain(std::iter::once(0))
        .collect();
    // The window is created asynchronously by eframe. Poll briefly, then
    // exit without changing anything if the title cannot be resolved.
    for _ in 0..200 {
        let hwnd = unsafe { FindWindowW(None, PCWSTR(title.as_ptr())) };
        if hwnd.0 != 0 {
            unsafe {
                let style = GetWindowLongPtrW(hwnd, GWL_EXSTYLE);
                let toolwindow_style = style | WS_EX_TOOLWINDOW.0 as isize;
                if toolwindow_style != style {
                    SetWindowLongPtrW(hwnd, GWL_EXSTYLE, toolwindow_style);
                }
            }
            return;
        }
        thread::sleep(Duration::from_millis(10));
    }
}

fn main() -> eframe::Result<()> {
    let mut options = eframe::NativeOptions::default();
    #[cfg(windows)]
    {
        configure_window(&mut options);
        // eframe creates the HWND inside run_native; style it from a bounded
        // helper thread while the native window is coming up.
        std::thread::spawn(apply_toolwindow_style);
    }
    eframe::run_native(
        blocker::OWN_WINDOW_TITLE,
        options,
        Box::new(|_cc| Box::new(FocusApp::new())),
    )
}
