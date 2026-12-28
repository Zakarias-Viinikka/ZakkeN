/// Replaces `{{date}}` with the local date (2026-12-28) and `{{time}}`
/// with the local 24-hour time (14:05).
pub fn fill_in_date_and_time_placeholders(template_text: &str) -> String {
    let now = js_sys::Date::new_0();
    let date = format!(
        "{:04}-{:02}-{:02}",
        now.get_full_year(),
        // js months start at 0
        now.get_month() + 1,
        now.get_date()
    );
    let time = format!("{:02}:{:02}", now.get_hours(), now.get_minutes());

    template_text
        .replace("{{date}}", &date)
        .replace("{{time}}", &time)
}
