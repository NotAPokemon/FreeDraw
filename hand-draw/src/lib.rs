use jni::EnvUnowned;
use jni::errors::{Error, Result as JniResult, ThrowRuntimeExAndDefault};
use jni::objects::{JBooleanArray, JClass, JFloatArray, JIntArray, JString};
use ort::session::Session;
use ort::value::Tensor;
use std::sync::{Mutex, OnceLock};

struct Ink2LatexEngine {
    encoder: Mutex<Session>,
    decoder: Mutex<Session>,
    vocab: Vec<String>,
}

static ENGINE: OnceLock<Ink2LatexEngine> = OnceLock::new();

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_korgi_jni_KorgiJNI_initModel<'local>(
    mut unowned_env: EnvUnowned<'local>,
    _class: JClass<'local>,
    encoder_path: JString<'local>,
    decoder_path: JString<'local>,
    vocab_path: JString<'local>,
) {
    unowned_env
        .with_env(|env| -> jni::errors::Result<()> {
            let enc_p = encoder_path.try_to_string(env)?;
            let dec_p = decoder_path.try_to_string(env)?;
            let voc_p = vocab_path.try_to_string(env)?;

            ENGINE.get_or_init(|| {
                let ort_env = ort::init().build().unwrap();
                let encoder = Session::builder(&ort_env)
                    .unwrap()
                    .commit_from_file(&enc_p)
                    .unwrap();
                let decoder = Session::builder(&ort_env)
                    .unwrap()
                    .commit_from_file(&dec_p)
                    .unwrap();

                let vocab_str: String = std::fs::read_to_string(&voc_p).unwrap();
                let vocab = serde_json::from_str::<serde_json::Value>(&vocab_str)
                    .ok()
                    .and_then(|value| {
                        value
                            .get("tokens")
                            .and_then(|tokens| tokens.as_array())
                            .map(|tokens| {
                                tokens
                                    .iter()
                                    .filter_map(|token| token.as_str().map(str::to_owned))
                                    .collect::<Vec<_>>()
                            })
                    })
                    .or_else(|| serde_json::from_str::<Vec<String>>(&vocab_str).ok())
                    .unwrap();

                Ink2LatexEngine {
                    encoder: Mutex::new(encoder),
                    decoder: Mutex::new(decoder),
                    vocab,
                }
            });

            Ok(())
        })
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_korgi_jni_KorgiJNI_executeModel<'local>(
    mut unowned_env: EnvUnowned<'local>,
    _class: JClass<'local>,
    e: JBooleanArray<'local>,
    size: JIntArray<'local>,
    x: JFloatArray<'local>,
    y: JFloatArray<'local>,
) -> JString<'local> {
    unowned_env
        .with_env(|env| -> JniResult<JString<'local>> {
            let engine = ENGINE.get().ok_or_else(|| Error::JavaException)?; // Or throw a custom IllegalStateException

            let num_strokes = size.len(env)?;
            let total_points = x.len(env)?;

            let mut e_buf = vec![false; num_strokes];
            let mut size_buf = vec![0i32; num_strokes];
            let mut x_buf = vec![0.0f32; total_points];
            let mut y_buf = vec![0.0f32; total_points];

            e.get_region(env, 0, &mut e_buf)?;
            size.get_region(env, 0, &mut size_buf)?;
            x.get_region(env, 0, &mut x_buf)?;
            y.get_region(env, 0, &mut y_buf)?;

            let mut strokes: Vec<Vec<(f32, f32)>> = Vec::with_capacity(num_strokes);
            let mut offset = 0usize;

            for i in 0..num_strokes {
                let len = size_buf[i] as usize;
                let is_erasing = e_buf[i];

                if !is_erasing && len > 0 {
                    let stroke_pts: Vec<(f32, f32)> = (offset..offset + len)
                        .map(|idx| (x_buf[idx], y_buf[idx]))
                        .collect();
                    strokes.push(stroke_pts);
                }
                offset += len;
            }

            let latex_output = run_inference(engine, &strokes).map_err(|_msg| {
                let _ = env.throw_new(
                    jni::jni_str!("java/lang/RuntimeException"),
                    jni::jni_str!("model inference failed"),
                );
                Error::JavaException
            })?;

            return JString::from_str(env, &latex_output);
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}


const STEP: f64 = 0.05;
const MAX_POINTS: usize = 1600;

fn percentile(sorted: &[f64], q: f64) -> f64 {
    let index = (sorted.len() - 1) as f64 * q;
    let lo = index.floor() as usize;
    let hi = index.ceil() as usize;
    sorted[lo] + (sorted[hi] - sorted[lo]) * (index - lo as f64)
}

fn resample(xy: &[(f64, f64)]) -> Vec<(f64, f64)> {
    let mut cumulative = Vec::with_capacity(xy.len());
    cumulative.push(0.0f64);
    for i in 1..xy.len() {
        let delta = (xy[i].0 - xy[i - 1].0).hypot(xy[i].1 - xy[i - 1].1);
        cumulative.push(cumulative[i - 1] + delta);
    }
    let length = cumulative[cumulative.len() - 1];
    if length < STEP {
        return vec![xy[0]];
    }

    let mut positions = vec![xy[0]];
    let mut distances = vec![0.0f64];
    for i in 1..xy.len() {
        if cumulative[i] - cumulative[i - 1] > 0.0 {
            positions.push(xy[i]);
            distances.push(cumulative[i]);
        }
    }

    let mut targets = Vec::new();
    let mut i = 0usize;
    while (i as f64) * STEP < length {
        targets.push(i as f64 * STEP);
        i += 1;
    }
    targets.push(length);

    let mut segment = 1usize;
    targets
        .iter()
        .map(|&target| {
            while segment < distances.len() - 1 && distances[segment] < target {
                segment += 1;
            }
            let (d0, d1) = (distances[segment - 1], distances[segment]);
            let ratio = (target - d0) / (d1 - d0);
            let (p0, p1) = (positions[segment - 1], positions[segment]);
            (p0.0 + ratio * (p1.0 - p0.0), p0.1 + ratio * (p1.1 - p0.1))
        })
        .collect()
}


fn compute_features(strokes: &[Vec<(f32, f32)>]) -> Result<Vec<f32>, String> {
    let strokes: Vec<Vec<(f64, f64)>> = strokes
        .iter()
        .filter(|s| !s.is_empty())
        .map(|s| s.iter().map(|&(x, y)| (x as f64, y as f64)).collect())
        .collect();
    if strokes.is_empty() {
        return Ok(Vec::new());
    }

    let mut xs: Vec<f64> = Vec::new();
    let mut ys: Vec<f64> = Vec::new();
    for stroke in &strokes {
        for &(x, y) in stroke {
            if !x.is_finite() || !y.is_finite() {
                return Err("ink coordinates must be finite".to_string());
            }
            xs.push(x);
            ys.push(y);
        }
    }
    xs.sort_by(|a, b| a.total_cmp(b));
    ys.sort_by(|a, b| a.total_cmp(b));

    let (min_x, min_y) = (xs[0], ys[0]);
    let height = percentile(&ys, 0.95) - percentile(&ys, 0.05);
    let width = percentile(&xs, 0.95) - percentile(&xs, 0.05);
    let scale = (if height >= 1e-6 { height } else { width }).max(1e-6);

    let mut rows: Vec<[f32; 8]> = Vec::new();
    for stroke in &strokes {
        let normalised: Vec<(f64, f64)> = stroke
            .iter()
            .map(|&(x, y)| ((x - min_x) / scale, (y - min_y) / scale))
            .collect();
        let xy = resample(&normalised);
        let n = xy.len() as f64;
        let center = (
            xy.iter().map(|p| p.0).sum::<f64>() / n,
            xy.iter().map(|p| p.1).sum::<f64>() / n,
        );
        for i in 0..xy.len() {
            let (x, y) = xy[i];
            let next = if i + 1 < xy.len() { xy[i + 1] } else { xy[i] };
            rows.push([
                x as f32,
                y as f32,
                (next.0 - x) as f32,
                (next.1 - y) as f32,
                if i == 0 { 1.0 } else { 0.0 },
                if i + 1 == xy.len() { 1.0 } else { 0.0 },
                (center.0 - x) as f32,
                (center.1 - y) as f32,
            ]);
        }
    }

    if rows.len() > MAX_POINTS {
        let last = (rows.len() - 1) as f64;
        let picked: Vec<[f32; 8]> = (0..MAX_POINTS)
            .map(|i| {
                let position = i as f64 * last / (MAX_POINTS - 1) as f64;
                rows[(position + 0.5).floor() as usize]
            })
            .collect();
        rows = picked;
    }

    Ok(rows.into_iter().flatten().collect())
}


const FUNCTION_NAMES: [&str; 21] = [
    "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "lim", "sin", "cos", "tan", "cot", "sec",
    "csc", "log", "exp", "max", "min", "det", "sup", "inf", "ln",
];

fn is_single_letter(token: &str) -> bool {
    let mut chars = token.chars();
    match (chars.next(), chars.next()) {
        (Some(c), None) => c.is_alphabetic(),
        _ => false,
    }
}
fn tidy(tokens: &[String]) -> Vec<String> {
    let mut out = Vec::with_capacity(tokens.len());
    let mut i = 0usize;
    while i < tokens.len() {
        let preceded_by_letter = i > 0 && is_single_letter(&tokens[i - 1]);
        let matched = if preceded_by_letter {
            None
        } else {
            FUNCTION_NAMES.iter().find(|name| {
                let n = name.len();
                i + n <= tokens.len()
                    && name
                        .chars()
                        .enumerate()
                        .all(|(j, c)| tokens[i + j].chars().eq(std::iter::once(c)))
            })
        };
        match matched {
            Some(name) => {
                out.push(format!("\\{}", name));
                i += name.len();
            }
            None => {
                out.push(tokens[i].clone());
                i += 1;
            }
        }
    }
    out
}

fn to_latex(tokens: &[String]) -> String {
    let mut out = String::new();
    for token in tokens {
        let ends_with_command = {
            let letters = out.chars().rev().take_while(|c| c.is_ascii_alphabetic()).count();
            letters > 0 && out[..out.len() - letters].ends_with('\\')
        };
        if ends_with_command && token.chars().next().map_or(false, |c| c.is_alphabetic()) {
            out.push(' ');
        }
        out.push_str(token);
    }
    out
}

fn run_inference(engine: &Ink2LatexEngine, strokes: &[Vec<(f32, f32)>]) -> Result<String, String> {
    let points = compute_features(strokes)?;
    let point_count = points.len() / 8;
    if point_count == 0 {
        return Ok(String::new());
    }

    let point_mask = vec![true; point_count];
    let points_tensor = Tensor::from_array((vec![1_usize, point_count, 8], points))
        .map_err(|error| error.to_string())?;
    let mask_tensor = Tensor::from_array((vec![1_usize, point_count], point_mask.clone()))
        .map_err(|error| error.to_string())?;

    let mut encoder = engine
        .encoder
        .lock()
        .map_err(|_| "encoder mutex is poisoned".to_string())?;
    let encoder_outputs = encoder
        .run(ort::inputs![
            "points" => points_tensor,
            "point_mask" => mask_tensor,
        ])
        .map_err(|error| error.to_string())?;

    let (_, memory_data) = encoder_outputs["memory"]
        .try_extract_tensor::<f32>()
        .map_err(|error| error.to_string())?;
    let memory_shape = encoder_outputs["memory"]
        .try_extract_tensor::<f32>()
        .map_err(|error| error.to_string())?
        .0
        .clone();
    let memory_data = memory_data.to_vec();

    let (_, memory_mask_data) = encoder_outputs["memory_mask"]
        .try_extract_tensor::<bool>()
        .map_err(|error| error.to_string())?;
    let memory_mask_shape = encoder_outputs["memory_mask"]
        .try_extract_tensor::<bool>()
        .map_err(|error| error.to_string())?
        .0
        .clone();
    let memory_mask_data = memory_mask_data.to_vec();

    let memory_shape_usize: Vec<usize> = memory_shape.iter().map(|dim| *dim as usize).collect();
    let memory_mask_shape_usize: Vec<usize> =
        memory_mask_shape.iter().map(|dim| *dim as usize).collect();
    let memory_tensor =
        Tensor::from_array((memory_shape_usize, memory_data)).map_err(|error| error.to_string())?;
    let memory_mask_tensor = Tensor::from_array((memory_mask_shape_usize, memory_mask_data))
        .map_err(|error| error.to_string())?;

    const PAD: usize = 0;
    const BOS: usize = 1;
    const EOS: usize = 2;

    let mut previous_tokens = vec![BOS as i64];
    let mut decoder = engine
        .decoder
        .lock()
        .map_err(|_| "decoder mutex is poisoned".to_string())?;

    for _ in 0..160 {
        let prefix_len = previous_tokens.len();
        let previous_tensor =
            Tensor::from_array((vec![1_usize, prefix_len], previous_tokens.clone()))
                .map_err(|error| error.to_string())?;
        let decoder_outputs = decoder
            .run(ort::inputs![
                "previous_tokens" => previous_tensor,
                "memory" => memory_tensor.clone(),
                "memory_mask" => memory_mask_tensor.clone(),
            ])
            .map_err(|error| error.to_string())?;

        let (logits_shape, logits) = decoder_outputs["logits"]
            .try_extract_tensor::<f32>()
            .map_err(|error| error.to_string())?;
        let vocab_size = *logits_shape.last().ok_or("empty logits shape")? as usize;
        let last = &logits[logits.len() - vocab_size..];

        let mut best_index = EOS;
        let mut best_score = f32::NEG_INFINITY;
        for (index, &score) in last.iter().enumerate() {
            if index == PAD || index == BOS {
                continue;
            }
            if score > best_score {
                best_score = score;
                best_index = index;
            }
        }

        if best_index == EOS {
            break;
        }
        previous_tokens.push(best_index as i64);
    }

    let tokens: Vec<String> = previous_tokens[1..]
        .iter()
        .filter(|&&id| id >= 3)
        .filter_map(|&id| engine.vocab.get(id as usize).cloned())
        .collect();

    Ok(to_latex(&tidy(&tokens)))
}