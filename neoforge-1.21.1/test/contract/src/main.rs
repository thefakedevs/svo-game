#![allow(dead_code)]
mod model;
mod aggregation;
mod parser;

fn main() {
    let path = std::path::PathBuf::from(std::env::args().nth(1).expect("timeline path"));
    let game_id = uuid::Uuid::parse_str(path.parent().unwrap().file_name().unwrap().to_str().unwrap()).unwrap();
    let raw = std::fs::read(path).unwrap();
    let mut stream = parser::TimelineStream::new(game_id, 64*1024*1024);
    for chunk in raw.chunks(17) {stream.push_chunk(chunk).unwrap();}
    let result = stream.finish().unwrap();
    let summary = result.aggregate;
    println!("Status {}: {} bytes, {} events, {:?}", summary.status, result.byte_count, summary.event_count, summary.event_counts);
    println!("Warnings: {:?}", summary.warnings);
    for p in &summary.players {
        let s = &p.stats;
        println!("team {:?}: kills {}, deaths {}, suicides {}, teamkills {}, headshots {}, vehicle destructions {}", p.final_team, s.kills, s.deaths, s.suicides, s.teamkills, s.headshots, s.vehicle_destructions);
    }
    assert_eq!(summary.status, "completed");
    assert!(summary.warnings.is_empty());
    if summary.mode_id.as_deref() == Some("trigger") {
        assert_eq!(summary.winning_team.as_deref(), Some("green"));
        assert_eq!(summary.scores.as_ref().unwrap()["green"], 15);
        assert!(summary.event_counts.get("trigger_presence").unwrap() >= &2);
        let player = summary.players.iter().find(|p| p.stats.kills == 1).unwrap();
        assert_eq!(player.final_team.as_deref(), Some("green"));
        assert!(player.stats.trigger_time_ms.unwrap() >= 40_000);
        assert!(player.stats.outer_zone_time_ms.unwrap() >= 5_000);
        assert_eq!(player.stats.wins, 1);
        println!("Trigger from NeoForge, {} ms inside / {} ms outside", player.stats.trigger_time_ms.unwrap(), player.stats.outer_zone_time_ms.unwrap());
        return;
    }
    assert_eq!(summary.event_counts.get("money_movement"),Some(&3));
    assert!(summary.players.iter().any(|p| p.stats.kills == 1 && p.stats.teamkills == 1 && p.stats.suicides == 1 && p.stats.headshots == 3));
    assert_eq!(summary.winning_team.as_deref(), Some("Attack"));
    assert_eq!(summary.event_counts.get("game_started"),Some(&1));
    assert_eq!(summary.event_counts.get("game_ended"),Some(&1));
}
