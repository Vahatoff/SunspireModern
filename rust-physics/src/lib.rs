use jni::objects::{JByteBuffer, JClass};
use jni::sys::{jboolean, jdouble, jlong};
use jni::JNIEnv;
use std::f64::consts::PI;

/// Shared state layout in DirectByteBuffer (48 f64 = 384 bytes):
/// Inputs (written by Java before step):
///   [0]  input_w (0 or 1)
///   [1]  input_s (0 or 1)
///   [2]  input_a (0 or 1)
///   [3]  input_d (0 or 1)
///   [4]  input_brake (0 or 1)
///   [5]  target_world_yaw_rad
///   [6]  target_gun_pitch_rad
///   [7]  has_gunner (0 or 1)
///   [8..22] 15 ground heights (5 longitudinal z x 3 lateral x):
///           iz in 0..5: lz = [+2.55, +1.275, 0.0, -1.275, -2.55] (front -> rear)
///           ix in 0..3: lx = [+1.45, 0.0, -1.45]                 (left, center, right)
///           NaN (or < -1e6) means no valid floor (e.g. solid vertical wall column).
///   [23] wall_blocked (0 or 1)
///   [24] fire_requested (0 or 1)
///   [25] is_destroyed (0 or 1)
///   [26] side_blocked_left (0 or 1)
///   [27] side_blocked_right (0 or 1)
///
/// Outputs (written by Rust after step):
///   [28] pos_x
///   [29] pos_y
///   [30] pos_z
///   [31] forward_speed
///   [32] hull_yaw
///   [33] hull_pitch
///   [34] hull_roll
///   [35] rel_turret_yaw
///   [36] gun_pitch
///   [37] recoil_offset
///   [38] left_wheel_angle
///   [39] right_wheel_angle
///   [40] left_track_scroll
///   [41] right_track_scroll
///   [42] reload_ticks_left
///   [43] smoke_cooldown_ticks
///   [44] did_fire (0 or 1)
///   [45] grounded_fraction (0.0..1.0)
///   [46] landing_impact (>= 0.0)
///   [47] vel_y
const CONTACT_LZ: [f64; 5] = [2.55, 1.275, 0.0, -1.275, -2.55];
const CONTACT_LX: [f64; 3] = [1.45, 0.0, -1.45];
const CONTACT_W: [f64; 3] = [1.0, 0.6, 1.0];
const TOTAL_CONTACT_W: f64 = 13.0;
const PIVOT_Y: f64 = 1.0;

#[repr(C)]
pub struct TankPhysicsState {
    pub pos_x: f64,
    pub pos_y: f64,
    pub pos_z: f64,
    pub vel_y: f64,
    pub air_vel_x: f64,
    pub air_vel_z: f64,
    pub forward_speed: f64,
    pub grounded_fraction: f64,

    pub hull_yaw: f64,
    pub hull_pitch: f64,
    pub hull_roll: f64,
    pub pitch_vel: f64,
    pub roll_vel: f64,

    pub rel_turret_yaw: f64,
    pub gun_pitch: f64,
    pub recoil_offset: f64,

    pub left_wheel_angle: f64,
    pub right_wheel_angle: f64,
    pub left_track_scroll: f64,
    pub right_track_scroll: f64,

    pub reload_ticks_left: i32,
    pub smoke_cooldown_ticks: i32,

    // Config
    pub max_forward_speed: f64,
    pub max_reverse_speed: f64,
    pub speed_scale: f64,
    pub acceleration: f64,
    pub turn_speed_rad: f64,
    pub turret_yaw_speed_rad: f64,
    pub turret_pitch_speed_rad: f64,
    pub min_gun_pitch_rad: f64,
    pub max_gun_pitch_rad: f64,
    pub reload_ticks_max: i32,
    pub smoke_cooldown_max: i32,
}

fn normalize_angle(mut a: f64) -> f64 {
    while a > PI {
        a -= 2.0 * PI;
    }
    while a < -PI {
        a += 2.0 * PI;
    }
    a
}

#[no_mangle]
pub extern "system" fn Java_ru_navihacker_sunspire_tank_NativePhysics_createTank(
    _env: JNIEnv,
    _class: JClass,
    x: jdouble,
    y: jdouble,
    z: jdouble,
    yaw_rad: jdouble,
    max_fwd: jdouble,
    max_rev: jdouble,
    accel: jdouble,
    turn_rad: jdouble,
    turret_yaw_rad: jdouble,
    turret_pitch_rad: jdouble,
    min_gun_rad: jdouble,
    max_gun_rad: jdouble,
    reload_ticks: jlong,
    smoke_ticks: jlong,
) -> jlong {
    let state = Box::new(TankPhysicsState {
        pos_x: x,
        pos_y: y,
        pos_z: z,
        vel_y: 0.0,
        air_vel_x: 0.0,
        air_vel_z: 0.0,
        forward_speed: 0.0,
        grounded_fraction: 1.0,
        hull_yaw: yaw_rad,
        hull_pitch: 0.0,
        hull_roll: 0.0,
        pitch_vel: 0.0,
        roll_vel: 0.0,
        rel_turret_yaw: 0.0,
        gun_pitch: 0.0,
        recoil_offset: 0.0,
        left_wheel_angle: 0.0,
        right_wheel_angle: 0.0,
        left_track_scroll: 0.0,
        right_track_scroll: 0.0,
        reload_ticks_left: 0,
        smoke_cooldown_ticks: 0,
        max_forward_speed: max_fwd,
        max_reverse_speed: max_rev,
        speed_scale: 1.0,
        acceleration: accel,
        turn_speed_rad: turn_rad,
        turret_yaw_speed_rad: turret_yaw_rad,
        turret_pitch_speed_rad: turret_pitch_rad,
        min_gun_pitch_rad: min_gun_rad,
        max_gun_pitch_rad: max_gun_rad,
        reload_ticks_max: reload_ticks as i32,
        smoke_cooldown_max: smoke_ticks as i32,
    });
    Box::into_raw(state) as jlong
}

#[no_mangle]
pub extern "system" fn Java_ru_navihacker_sunspire_tank_NativePhysics_destroyTank(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe {
            drop(Box::from_raw(handle as *mut TankPhysicsState));
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_ru_navihacker_sunspire_tank_NativePhysics_applyShock(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    dv_y: jdouble,
    d_pitch_vel: jdouble,
    d_roll_vel: jdouble,
) {
    if handle == 0 {
        return;
    }
    let st = unsafe { &mut *(handle as *mut TankPhysicsState) };
    st.vel_y += dv_y;
    st.pitch_vel += d_pitch_vel;
    st.roll_vel += d_roll_vel;
}

#[no_mangle]
pub extern "system" fn Java_ru_navihacker_sunspire_tank_NativePhysics_setSpeedScale(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    scale: jdouble,
) {
    if handle == 0 {
        return;
    }
    let st = unsafe { &mut *(handle as *mut TankPhysicsState) };
    st.speed_scale = scale.clamp(0.1, 2.0);
}

#[no_mangle]
pub extern "system" fn Java_ru_navihacker_sunspire_tank_NativePhysics_applyTowStep(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    new_x: jdouble,
    new_z: jdouble,
    new_yaw: jdouble,
    signed_roll_dist: jdouble,
) {
    if handle == 0 {
        return;
    }
    let st = unsafe { &mut *(handle as *mut TankPhysicsState) };
    st.pos_x = new_x;
    st.pos_z = new_z;
    st.hull_yaw = normalize_angle(new_yaw);
    st.forward_speed = 0.0;
    st.air_vel_x = 0.0;
    st.air_vel_z = 0.0;

    let wheel_radius = 0.45;
    st.left_wheel_angle += signed_roll_dist / wheel_radius;
    st.right_wheel_angle += signed_roll_dist / wheel_radius;
    st.left_track_scroll += signed_roll_dist * 2.5;
    st.right_track_scroll += signed_roll_dist * 2.5;
}

#[inline]
fn contact_point_world_y(pos_y: f64, pitch: f64, roll: f64, lx: f64, lz: f64) -> f64 {
    let cos_p = pitch.cos();
    let sin_p = pitch.sin();
    let cos_r = roll.cos();
    let sin_r = roll.sin();
    // Local point (lx, -PIVOT_Y, lz) rotated by rotateX(-pitch) * rotateZ(roll) around (0, PIVOT_Y, 0)
    pos_y + PIVOT_Y + (-PIVOT_Y * cos_r + lx * sin_r) * cos_p + lz * sin_p
}

fn step_tank_internal(st: &mut TankPhysicsState, io: &mut [f64]) {
    if st.reload_ticks_left > 0 {
        st.reload_ticks_left -= 1;
    }
    if st.smoke_cooldown_ticks > 0 {
        st.smoke_cooldown_ticks -= 1;
    }

    // 1. Inputs & driver controls
    let is_destroyed = io[25] > 0.5;
    let w = !is_destroyed && io[0] > 0.5;
    let s = !is_destroyed && io[1] > 0.5;
    let a = !is_destroyed && io[2] > 0.5;
    let d = !is_destroyed && io[3] > 0.5;
    let brake = is_destroyed || io[4] > 0.5;
    let wall_blocked = io[23] > 0.5;
    let side_blocked_left = io[26] > 0.5;
    let side_blocked_right = io[27] > 0.5;

    let mut grounds = [f64::NAN; 15];
    for i in 0..15 {
        let g = io[8 + i];
        if g.is_finite() && g > -1.0e6 {
            grounds[i] = if is_destroyed { g - 0.12 } else { g };
        }
    }

    let eff_max_fwd = st.max_forward_speed * st.speed_scale;
    let eff_max_rev = st.max_reverse_speed * st.speed_scale;

    let prev_grounded = st.grounded_fraction;
    let is_grounded = prev_grounded > 0.05;
    let traction = if is_grounded {
        (prev_grounded / 0.45).clamp(0.25, 1.0)
    } else {
        0.0
    };

    if is_destroyed {
        if is_grounded {
            st.forward_speed *= 0.80;
        }
    } else if is_grounded {
        if brake {
            if st.forward_speed.abs() > 0.1 {
                st.pitch_vel -= st.forward_speed.signum() * 0.014 * traction;
            }
            st.forward_speed *= 1.0 - 0.28 * traction;
        } else if w && !s {
            let prev = st.forward_speed;
            st.forward_speed = (st.forward_speed + st.acceleration * traction).min(eff_max_fwd);
            if prev < 0.05 && st.forward_speed > 0.05 {
                st.pitch_vel += 0.014 * traction;
            }
        } else if s && !w {
            st.forward_speed = (st.forward_speed - st.acceleration * 0.85 * traction).max(-eff_max_rev);
        } else {
            st.forward_speed *= 1.0 - 0.08 * traction;
        }
    } else {
        // Airborne: tracks coast gently without ground traction
        st.forward_speed *= 0.985;
    }

    if st.forward_speed.abs() < 0.003 && is_grounded {
        st.forward_speed = 0.0;
    }

    let mut turn_dir = 0.0;
    if !is_destroyed && is_grounded {
        if a && !d {
            turn_dir = -1.0;
        } else if d && !a {
            turn_dir = 1.0;
        }
    }
    if turn_dir != 0.0 {
        let factor = if st.forward_speed < -0.05 { -1.0 } else { 1.0 };
        let eff_turn = st.turn_speed_rad * (0.65 + 0.35 * st.speed_scale) * traction;
        st.hull_yaw = normalize_angle(st.hull_yaw + turn_dir * factor * eff_turn);
    }

    // Differential track & wheel kinematics
    let half_track_width = 1.45;
    let angular_vel = turn_dir * st.turn_speed_rad * traction;
    let left_track_vel = st.forward_speed + angular_vel * half_track_width;
    let right_track_vel = st.forward_speed - angular_vel * half_track_width;

    let wheel_radius = 0.45;
    st.left_wheel_angle += left_track_vel / wheel_radius;
    st.right_wheel_angle += right_track_vel / wheel_radius;
    st.left_track_scroll += left_track_vel * 2.5;
    st.right_track_scroll += right_track_vel * 2.5;

    // 2. Gunner turret & barrel drive
    let has_gunner = !is_destroyed && io[7] > 0.5;
    if is_destroyed {
        let target_droop = -0.22_f64.clamp(st.min_gun_pitch_rad - 0.15, st.max_gun_pitch_rad);
        let pitch_diff = target_droop - st.gun_pitch;
        if pitch_diff.abs() > 0.004 {
            st.gun_pitch += pitch_diff.clamp(-0.025, 0.025);
        }
    } else if has_gunner {
        let target_world_yaw = io[5];
        let desired_rel_yaw = normalize_angle(target_world_yaw - st.hull_yaw);
        let yaw_diff = normalize_angle(desired_rel_yaw - st.rel_turret_yaw);
        if yaw_diff.abs() > 0.008 {
            let step = yaw_diff.clamp(-st.turret_yaw_speed_rad, st.turret_yaw_speed_rad);
            st.rel_turret_yaw = normalize_angle(st.rel_turret_yaw + step);
        }

        let target_gun_pitch = io[6].clamp(st.min_gun_pitch_rad, st.max_gun_pitch_rad);
        let pitch_diff = target_gun_pitch - st.gun_pitch;
        if pitch_diff.abs() > 0.006 {
            st.gun_pitch += pitch_diff.clamp(-st.turret_pitch_speed_rad, st.turret_pitch_speed_rad);
        }
    }

    // 3. Fire cannon if requested and reloaded
    let mut did_fire = 0.0;
    if !is_destroyed && io[24] > 0.5 && st.reload_ticks_left <= 0 {
        st.reload_ticks_left = st.reload_ticks_max;
        if st.reload_ticks_max <= 6 {
            st.recoil_offset = 0.14;
            st.pitch_vel += st.rel_turret_yaw.cos() * 0.0025;
            st.roll_vel += st.rel_turret_yaw.sin() * 0.0025;
        } else {
            st.recoil_offset = 0.65;
            st.pitch_vel += st.rel_turret_yaw.cos() * 0.045;
            st.roll_vel += st.rel_turret_yaw.sin() * 0.045;
        }
        did_fire = 1.0;
    }

    // 4. Multi-point unilateral rigid-body suspension, cliff-edge tipping & non-penetration (4 substeps)
    const SUBSTEPS: usize = 4;
    const DT: f64 = 1.0 / (SUBSTEPS as f64);
    const GRAVITY: f64 = 0.08;
    const K_SPRING: f64 = 0.45;
    const C_DAMP: f64 = 0.36;
    const I_PITCH: f64 = 4.2;
    const I_ROLL: f64 = 2.2;
    const RIDE_BIAS: f64 = 0.014;
    const MAX_TILT_RAD: f64 = 52.0_f64.to_radians();

    let mut landing_impact = 0.0_f64;
    let mut last_supported_w = 0.0_f64;
    let mut last_front_supported = 0usize;
    let mut last_rear_supported = 0usize;
    let mut last_left_supported = 0usize;
    let mut last_right_supported = 0usize;
    let mut last_max_pen = 0.0_f64;

    for _ in 0..SUBSTEPS {
        let mut force_y = -GRAVITY;
        let mut torque_pitch = 0.0;
        let mut torque_roll = 0.0;
        let mut supported_w = 0.0;
        let mut front_sup = 0usize;
        let mut rear_sup = 0usize;
        let mut left_sup = 0usize;
        let mut right_sup = 0usize;

        let cos_p = st.hull_pitch.cos();
        let cos_r = st.hull_roll.cos();
        let mut max_pen = 0.0_f64;

        for iz in 0..5 {
            let lz = CONTACT_LZ[iz];
            for ix in 0..3 {
                let g = grounds[iz * 3 + ix];
                if !g.is_finite() {
                    continue;
                }
                let lx = CONTACT_LX[ix];
                let w_pt = CONTACT_W[ix];
                let y_pt = contact_point_world_y(st.pos_y, st.hull_pitch, st.hull_roll, lx, lz) - RIDE_BIAS;
                let pen = g - y_pt;

                // Ignore overhead ledges/ceilings far above the track point so falling tanks never snag upward
                if pen > 1.35 {
                    continue;
                }

                if pen > 0.0 {
                    supported_w += w_pt;
                    if lz > 0.1 { front_sup += 1; }
                    if lz < -0.1 { rear_sup += 1; }
                    if lx > 0.1 { left_sup += 1; }
                    if lx < -0.1 { right_sup += 1; }
                    if pen > max_pen {
                        max_pen = pen;
                    }

                    let vy_pt = st.vel_y
                        + lz * cos_p * st.pitch_vel
                        + lx * cos_r * cos_p * st.roll_vel;

                    // Clamp single-point spring compression so 1-block steps climb smoothly without bouncing into orbit
                    let pen_spring = pen.min(0.75);
                    let f_normal = (K_SPRING * pen_spring - C_DAMP * vy_pt).max(0.0);
                    let f_weighted = w_pt * f_normal;

                    force_y += f_weighted;
                    torque_pitch += f_weighted * lz;
                    torque_roll += f_weighted * lx;
                }
            }
        }

        if supported_w > 0.0 {
            if st.vel_y < -0.22 {
                landing_impact = landing_impact.max(-st.vel_y);
            }
            if is_destroyed {
                // Slight knocked-out hull list when settled on ground
                torque_roll += (0.06 - st.hull_roll) * 0.45;
            }
            // Mild angular friction when tracks are in contact with ground
            torque_pitch -= st.pitch_vel * 0.35;
            torque_roll -= st.roll_vel * 0.35;
        } else {
            // Mid-air: natural heavy angular inertia + gentle nose-heavy droop
            st.pitch_vel *= 0.975;
            st.roll_vel *= 0.975;
            if st.hull_pitch > -0.45 {
                torque_pitch -= 0.012;
            }
        }

        st.vel_y = (st.vel_y + force_y * DT).clamp(-1.25, 0.42);
        st.pos_y += st.vel_y * DT;

        st.pitch_vel = (st.pitch_vel + (torque_pitch / I_PITCH) * DT).clamp(-0.22, 0.22);
        st.roll_vel = (st.roll_vel + (torque_roll / I_ROLL) * DT).clamp(-0.24, 0.24);
        st.hull_pitch += st.pitch_vel * DT;
        st.hull_roll += st.roll_vel * DT;

        if st.hull_pitch > MAX_TILT_RAD {
            st.hull_pitch = MAX_TILT_RAD;
            if st.pitch_vel > 0.0 { st.pitch_vel = 0.0; }
        } else if st.hull_pitch < -MAX_TILT_RAD {
            st.hull_pitch = -MAX_TILT_RAD;
            if st.pitch_vel < 0.0 { st.pitch_vel = 0.0; }
        }
        if st.hull_roll > MAX_TILT_RAD {
            st.hull_roll = MAX_TILT_RAD;
            if st.roll_vel > 0.0 { st.roll_vel = 0.0; }
        } else if st.hull_roll < -MAX_TILT_RAD {
            st.hull_roll = -MAX_TILT_RAD;
            if st.roll_vel < 0.0 { st.roll_vel = 0.0; }
        }

        // Hard non-penetration projection so tracks/belly NEVER sink underground near cliffs or hard drops
        let mut post_max_pen = 0.0_f64;
        for iz in 0..5 {
            let lz = CONTACT_LZ[iz];
            for ix in 0..3 {
                let g = grounds[iz * 3 + ix];
                if !g.is_finite() {
                    continue;
                }
                let lx = CONTACT_LX[ix];
                let y_pt = contact_point_world_y(st.pos_y, st.hull_pitch, st.hull_roll, lx, lz);
                let pen = g - y_pt;
                if pen > 0.0 && pen <= 1.35 && pen > post_max_pen {
                    post_max_pen = pen;
                }
            }
        }
        if post_max_pen > 0.015 {
            // Smooth lift on 1-block climb, strong lift on deep landings
            let lift = if post_max_pen > 0.25 {
                (post_max_pen - 0.015) * 0.45
            } else {
                (post_max_pen - 0.015) * 0.72
            };
            st.pos_y += lift;
            if st.vel_y < 0.0 {
                st.vel_y *= 0.35;
            }
        }

        last_supported_w = supported_w;
        last_front_supported = front_sup;
        last_rear_supported = rear_sup;
        last_left_supported = left_sup;
        last_right_supported = right_sup;
        last_max_pen = post_max_pen.max(max_pen);
    }

    st.grounded_fraction = (last_supported_w / TOTAL_CONTACT_W).clamp(0.0, 1.0);

    // 5. Horizontal motion, slope gravity, cliff-edge tipping slide & wall collision
    let fwd_x = -st.hull_yaw.sin();
    let fwd_z = st.hull_yaw.cos();
    let right_x = -st.hull_yaw.cos();
    let right_z = -st.hull_yaw.sin();

    let tipping_nose_off = st.grounded_fraction > 0.0 && last_front_supported == 0 && st.hull_pitch < -0.16;
    let tipping_rear_off = st.grounded_fraction > 0.0 && last_rear_supported == 0 && st.hull_pitch > 0.16;
    let tipping_right_off = st.grounded_fraction > 0.0 && last_right_supported == 0 && st.hull_roll > 0.18;
    let tipping_left_off = st.grounded_fraction > 0.0 && last_left_supported == 0 && st.hull_roll < -0.18;

    if st.grounded_fraction > 0.05 {
        if tipping_nose_off || tipping_rear_off {
            // Gravity slides a tank that has tipped past its center of mass off the cliff edge
            let slide_acc = -st.hull_pitch.sin() * 0.065;
            st.forward_speed = (st.forward_speed + slide_acc).clamp(-0.55, 0.55);
        } else if !brake && !is_destroyed && st.hull_pitch.abs() > 0.06 {
            // Subtle realistic slope gravity on normal hills
            let slope_acc = -st.hull_pitch.sin() * 0.008;
            st.forward_speed = (st.forward_speed + slope_acc).clamp(-eff_max_rev * 1.2, eff_max_fwd * 1.2);
        }

        if !wall_blocked {
            st.pos_x += fwd_x * st.forward_speed;
            st.pos_z += fwd_z * st.forward_speed;
            st.air_vel_x = fwd_x * st.forward_speed;
            st.air_vel_z = fwd_z * st.forward_speed;
        } else {
            if st.forward_speed.abs() > 0.02 {
                st.pitch_vel += st.forward_speed.signum() * 0.02;
            }
            st.forward_speed = 0.0;
            st.air_vel_x = 0.0;
            st.air_vel_z = 0.0;
        }

        // Sideways tipping slide when center of mass crosses a side cliff edge
        if tipping_right_off && !side_blocked_right {
            let lat_slide = st.hull_roll.sin() * 0.24;
            st.pos_x += right_x * lat_slide;
            st.pos_z += right_z * lat_slide;
            st.air_vel_x += right_x * lat_slide * 0.5;
            st.air_vel_z += right_z * lat_slide * 0.5;
        } else if tipping_left_off && !side_blocked_left {
            let lat_slide = (-st.hull_roll).sin() * 0.24;
            st.pos_x -= right_x * lat_slide;
            st.pos_z -= right_z * lat_slide;
            st.air_vel_x -= right_x * lat_slide * 0.5;
            st.air_vel_z -= right_z * lat_slide * 0.5;
        }
    } else {
        // Airborne momentum preservation when falling off a cliff
        st.air_vel_x *= 0.992;
        st.air_vel_z *= 0.992;
        if !wall_blocked {
            st.pos_x += st.air_vel_x;
            st.pos_z += st.air_vel_z;
        } else {
            st.air_vel_x = 0.0;
            st.air_vel_z = 0.0;
        }
    }

    // Idle deadzone to eliminate micro-jitter when parked
    if st.grounded_fraction > 0.0
        && !tipping_nose_off
        && !tipping_rear_off
        && !tipping_left_off
        && !tipping_right_off
        && st.forward_speed.abs() < 0.003
        && st.vel_y.abs() < 0.006
        && st.pitch_vel.abs() < 0.002
        && st.roll_vel.abs() < 0.002
        && last_max_pen < 0.025
    {
        st.vel_y = 0.0;
        st.pitch_vel = 0.0;
        st.roll_vel = 0.0;
    }

    // Recoil recovery
    st.recoil_offset *= 0.78;
    if st.recoil_offset < 0.005 {
        st.recoil_offset = 0.0;
    }

    // Write outputs [28..47]
    io[28] = st.pos_x;
    io[29] = st.pos_y;
    io[30] = st.pos_z;
    io[31] = st.forward_speed;
    io[32] = st.hull_yaw;
    io[33] = st.hull_pitch;
    io[34] = st.hull_roll;
    io[35] = st.rel_turret_yaw;
    io[36] = st.gun_pitch;
    io[37] = st.recoil_offset;
    io[38] = st.left_wheel_angle;
    io[39] = st.right_wheel_angle;
    io[40] = st.left_track_scroll;
    io[41] = st.right_track_scroll;
    io[42] = st.reload_ticks_left as f64;
    io[43] = st.smoke_cooldown_ticks as f64;
    io[44] = did_fire;
    io[45] = st.grounded_fraction;
    io[46] = landing_impact;
    io[47] = st.vel_y;
}

#[no_mangle]
pub extern "system" fn Java_ru_navihacker_sunspire_tank_NativePhysics_stepTank(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    buffer: JByteBuffer,
) -> jboolean {
    if handle == 0 {
        return 0;
    }
    let ptr = match env.get_direct_buffer_address(&buffer) {
        Ok(p) => p as *mut f64,
        Err(_) => return 0,
    };
    let cap = match env.get_direct_buffer_capacity(&buffer) {
        Ok(c) => c,
        Err(_) => return 0,
    };
    if cap < 48 * 8 {
        return 0;
    }

    let io = unsafe { std::slice::from_raw_parts_mut(ptr, 48) };
    let st = unsafe { &mut *(handle as *mut TankPhysicsState) };
    step_tank_internal(st, io);
    1
}

// ==============================================================================
// AIRCRAFT 6-DOF FLIGHT & LANDING PHYSICS
// ==============================================================================

#[repr(C)]
pub struct AircraftPhysicsState {
    pub pos_x: f64,
    pub pos_y: f64,
    pub pos_z: f64,
    pub vel_y: f64,
    pub forward_speed: f64,
    pub throttle: f64,

    pub yaw: f64,
    pub pitch: f64,
    pub roll: f64,
    pub tow_speed_scale: f64,
    pub wreck_impact_done: bool,

    // Config
    pub max_speed: f64,
    pub takeoff_speed: f64,
    pub min_cruise_speed: f64,
    pub accel: f64,
    pub turn_rate_rad: f64,
    pub pitch_rate_rad: f64,
}

#[no_mangle]
pub extern "system" fn Java_ru_navihacker_sunspire_tank_NativePhysics_createAircraft(
    _env: JNIEnv,
    _class: JClass,
    x: jdouble,
    y: jdouble,
    z: jdouble,
    yaw_rad: jdouble,
    max_speed: jdouble,
    takeoff_speed: jdouble,
    min_cruise_speed: jdouble,
    accel: jdouble,
    turn_rate_rad: jdouble,
    pitch_rate_rad: jdouble,
) -> jlong {
    let state = Box::new(AircraftPhysicsState {
        pos_x: x,
        pos_y: y,
        pos_z: z,
        vel_y: 0.0,
        forward_speed: 0.0,
        throttle: 0.0,
        yaw: yaw_rad,
        pitch: 0.0,
        roll: 0.0,
        tow_speed_scale: 1.0,
        wreck_impact_done: false,
        max_speed,
        takeoff_speed,
        min_cruise_speed,
        accel,
        turn_rate_rad,
        pitch_rate_rad,
    });
    Box::into_raw(state) as jlong
}

#[no_mangle]
pub extern "system" fn Java_ru_navihacker_sunspire_tank_NativePhysics_destroyAircraft(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe {
            drop(Box::from_raw(handle as *mut AircraftPhysicsState));
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_ru_navihacker_sunspire_tank_NativePhysics_applyAircraftTowStep(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    new_x: jdouble,
    new_z: jdouble,
    new_yaw: jdouble,
) {
    if handle == 0 {
        return;
    }
    let st = unsafe { &mut *(handle as *mut AircraftPhysicsState) };
    st.pos_x = new_x;
    st.pos_z = new_z;
    st.yaw = normalize_angle(new_yaw);
    st.forward_speed = 0.0;
    st.throttle = 0.0;
}

#[no_mangle]
pub extern "system" fn Java_ru_navihacker_sunspire_tank_NativePhysics_stepAircraft(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    buffer: JByteBuffer,
) -> jboolean {
    if handle == 0 {
        return 0;
    }
    let ptr = match env.get_direct_buffer_address(&buffer) {
        Ok(p) => p as *mut f64,
        Err(_) => return 0,
    };
    let cap = match env.get_direct_buffer_capacity(&buffer) {
        Ok(c) => c,
        Err(_) => return 0,
    };
    if cap < 32 * 8 {
        return 0;
    }

    let io = unsafe { std::slice::from_raw_parts_mut(ptr, 32) };
    let st = unsafe { &mut *(handle as *mut AircraftPhysicsState) };

    let w = io[0] > 0.5;
    let s = io[1] > 0.5;
    let a = io[2] > 0.5;
    let d = io[3] > 0.5;
    let space = io[4] > 0.5;
    let target_yaw = io[5];
    let target_pitch = io[6].clamp(-1.18, 1.18);
    let has_fuel = io[7] > 0.5;
    let ground_y = io[8];
    let ground_pitch = io[9];
    let ground_roll = io[10];
    let wall_blocked = io[11] > 0.5;
    let is_destroyed = io[12] > 0.5;
    let has_pilot = io[13] > 0.5;

    let mut crash_impact = 0.0;
    let mut wreck_landed = 0.0;

    if is_destroyed {
        st.throttle = 0.0;
        let alt = st.pos_y - ground_y;
        if alt > 0.25 && !st.wreck_impact_done {
            st.forward_speed *= 0.985;
            st.vel_y = (st.vel_y - 0.055).max(-1.45);
            st.pitch = (st.pitch - 0.035).max(-0.85);
            st.roll = normalize_angle(st.roll + 0.085);
            st.yaw = normalize_angle(st.yaw + 0.03);

            let cos_p = st.pitch.cos();
            let dir_x = -st.yaw.sin() * cos_p;
            let dir_z = st.yaw.cos() * cos_p;
            if !wall_blocked {
                st.pos_x += dir_x * st.forward_speed;
                st.pos_z += dir_z * st.forward_speed;
            } else {
                st.forward_speed *= 0.4;
            }
            st.pos_y += st.vel_y;
            if st.pos_y <= ground_y {
                st.pos_y = ground_y;
                st.vel_y = 0.0;
                st.forward_speed = 0.0;
                st.wreck_impact_done = true;
                wreck_landed = 1.0;
            }
        } else {
            st.pos_y = ground_y;
            st.vel_y = 0.0;
            st.forward_speed = 0.0;
            st.pitch += (ground_pitch - st.pitch) * 0.2;
            st.roll += (ground_roll + 0.12 - st.roll) * 0.2;
        }
    } else {
        let alt = st.pos_y - ground_y;
        let on_ground = alt <= 0.22 && st.vel_y <= 0.08;

        if has_pilot && has_fuel {
            let max_throt = if space { 1.18 } else { 1.0 };
            let min_throt = if on_ground || alt < 7.0 { 0.0 } else { 0.26 };
            if space {
                st.throttle = (st.throttle + 0.045).min(1.18);
            } else if w && !s {
                st.throttle = (st.throttle + 0.025).min(max_throt);
            } else if s && !w {
                st.throttle = (st.throttle - 0.032).max(min_throt);
            } else if st.throttle > 1.0 {
                st.throttle = (st.throttle - 0.04).max(1.0);
            }
        } else {
            st.throttle = (st.throttle - 0.03).max(0.0);
        }

        let target_speed = if has_fuel || on_ground {
            st.throttle * st.max_speed * st.tow_speed_scale
        } else {
            0.0
        };

        if on_ground {
            if (s && st.throttle < 0.05) || !has_pilot {
                st.forward_speed *= 0.88;
            } else if has_pilot && has_fuel {
                let diff = target_speed - st.forward_speed;
                st.forward_speed += diff.clamp(-st.accel * 1.4, st.accel);
            } else {
                st.forward_speed *= 0.94;
            }
            if st.forward_speed.abs() < 0.004 && (!w && !space) {
                st.forward_speed = 0.0;
            }

            // Ground taxi steering
            if st.forward_speed > 0.015 && has_pilot {
                let mut turn = 0.0;
                if a && !d { turn -= 1.0; }
                if d && !a { turn += 1.0; }
                let mouse_yaw_diff = normalize_angle(target_yaw - st.yaw);
                let steer = if turn != 0.0 {
                    turn * 0.042
                } else {
                    mouse_yaw_diff.clamp(-0.028, 0.028)
                };
                st.yaw = normalize_angle(st.yaw + steer * (st.forward_speed / st.takeoff_speed).clamp(0.25, 1.0));
            }

            // Rotation on runway for liftoff
            if has_pilot && has_fuel && st.forward_speed >= st.takeoff_speed && (target_pitch > 0.07 || space) {
                let desired_up = target_pitch.max(0.18).min(0.45);
                st.pitch += (desired_up - st.pitch).clamp(-st.pitch_rate_rad, st.pitch_rate_rad);
                st.vel_y = (st.forward_speed * st.pitch.sin()).max(0.14);
                st.pos_y = ground_y + st.vel_y;
            } else {
                st.pos_y = ground_y;
                st.vel_y = 0.0;
                st.pitch += (ground_pitch - st.pitch) * 0.25;
                st.roll += (ground_roll - st.roll) * 0.25;
            }

            if !wall_blocked {
                st.pos_x += -st.yaw.sin() * st.forward_speed;
                st.pos_z += st.yaw.cos() * st.forward_speed;
            } else {
                if st.forward_speed > 0.45 {
                    crash_impact = st.forward_speed;
                }
                st.forward_speed = 0.0;
            }
        } else {
            // AIRBORNE 6-DOF SIMPLIFIED FLIGHT
            if has_fuel && has_pilot {
                let diff = target_speed - st.forward_speed;
                st.forward_speed += diff.clamp(-st.accel * 1.1, st.accel * 1.25);
            } else {
                // Deadstick glide bleed + mild gravity assist in dives
                st.forward_speed = (st.forward_speed * 0.992 - st.pitch.sin() * 0.014).clamp(0.12, st.max_speed);
            }

            let speed_authority = (st.forward_speed / st.min_cruise_speed).clamp(0.35, 1.15);
            if has_pilot {
                let yaw_diff = normalize_angle(target_yaw - st.yaw);
                let yaw_step = yaw_diff.clamp(-st.turn_rate_rad * speed_authority, st.turn_rate_rad * speed_authority);
                st.yaw = normalize_angle(st.yaw + yaw_step);

                let desired_pitch = if has_fuel { target_pitch } else { target_pitch.min(0.05) };
                let pitch_diff = desired_pitch - st.pitch;
                st.pitch = (st.pitch + pitch_diff.clamp(-st.pitch_rate_rad * speed_authority, st.pitch_rate_rad * speed_authority)).clamp(-1.18, 1.18);

                let mut roll_bias = 0.0;
                if a && !d { roll_bias = -0.65; }
                if d && !a { roll_bias = 0.65; }
                let bank_from_turn = (yaw_diff * 2.2).clamp(-1.05, 1.05);
                let target_roll = (bank_from_turn + roll_bias).clamp(-1.25, 1.25);
                st.roll += (target_roll - st.roll) * 0.16;
            } else {
                // Unmanned autopilot gentle level glide
                st.pitch += (-0.08 - st.pitch) * 0.06;
                st.roll *= 0.90;
            }

            let cos_p = st.pitch.cos();
            let dir_x = -st.yaw.sin() * cos_p;
            let dir_y = st.pitch.sin();
            let dir_z = st.yaw.cos() * cos_p;

            // Lift vs stall sink
            let stall_deficit = (1.0 - st.forward_speed / (st.min_cruise_speed * 0.85)).max(0.0);
            let sink = stall_deficit * 0.14 + if !has_fuel { 0.05 } else { 0.0 };
            st.vel_y = dir_y * st.forward_speed - sink;

            if !wall_blocked {
                st.pos_x += dir_x * st.forward_speed;
                st.pos_z += dir_z * st.forward_speed;
                st.pos_y += st.vel_y;
            } else {
                crash_impact = st.forward_speed.max(0.5);
                st.forward_speed *= 0.25;
                st.pos_x -= dir_x * 0.35;
                st.pos_z -= dir_z * 0.35;
            }

            // Ground touchdown / crash check
            if st.pos_y <= ground_y {
                let steep_dive = st.pitch < -0.34 && st.forward_speed > st.takeoff_speed * 1.15;
                let hard_sink = st.vel_y < -0.58;
                if steep_dive || hard_sink {
                    crash_impact = st.forward_speed.max(-st.vel_y);
                }
                st.pos_y = ground_y;
                st.vel_y = 0.0;
                st.pitch = ground_pitch;
                st.roll = ground_roll;
            }
        }
    }

    let agl = (st.pos_y - ground_y).max(0.0);
    io[14] = st.pos_x;
    io[15] = st.pos_y;
    io[16] = st.pos_z;
    io[17] = st.forward_speed;
    io[18] = st.throttle;
    io[19] = st.yaw;
    io[20] = st.pitch;
    io[21] = st.roll;
    io[22] = if agl > 0.35 { 1.0 } else { 0.0 };
    io[23] = if agl <= 3.5 { 1.0 } else { 0.0 };
    io[24] = st.vel_y;
    io[25] = crash_impact;
    io[26] = wreck_landed;

    1
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_tank(x: f64, y: f64, z: f64) -> TankPhysicsState {
        TankPhysicsState {
            pos_x: x,
            pos_y: y,
            pos_z: z,
            vel_y: 0.0,
            air_vel_x: 0.0,
            air_vel_z: 0.0,
            forward_speed: 0.0,
            grounded_fraction: 1.0,
            hull_yaw: 0.0, // facing +Z, right is -X, left is +X
            hull_pitch: 0.0,
            hull_roll: 0.0,
            pitch_vel: 0.0,
            roll_vel: 0.0,
            rel_turret_yaw: 0.0,
            gun_pitch: 0.0,
            recoil_offset: 0.0,
            left_wheel_angle: 0.0,
            right_wheel_angle: 0.0,
            left_track_scroll: 0.0,
            right_track_scroll: 0.0,
            reload_ticks_left: 0,
            smoke_cooldown_ticks: 0,
            max_forward_speed: 0.42,
            max_reverse_speed: 0.22,
            speed_scale: 1.0,
            acceleration: 0.03,
            turn_speed_rad: 0.06,
            turret_yaw_speed_rad: 0.08,
            turret_pitch_speed_rad: 0.05,
            min_gun_pitch_rad: -0.15,
            max_gun_pitch_rad: 0.35,
            reload_ticks_max: 60,
            smoke_cooldown_max: 100,
        }
    }

    fn run_step<F>(st: &mut TankPhysicsState, w: bool, terrain: F) -> [f64; 48]
    where
        F: Fn(f64, f64) -> f64,
    {
        let mut io = [0.0_f64; 48];
        io[0] = if w { 1.0 } else { 0.0 };
        let fwd_x = -st.hull_yaw.sin();
        let fwd_z = st.hull_yaw.cos();
        let right_x = -st.hull_yaw.cos();
        let right_z = -st.hull_yaw.sin();
        for iz in 0..5 {
            let lz = CONTACT_LZ[iz];
            for ix in 0..3 {
                let lx = CONTACT_LX[ix]; // +lx = left = -right
                let wx = st.pos_x + fwd_x * lz - right_x * lx;
                let wz = st.pos_z + fwd_z * lz - right_z * lx;
                io[8 + iz * 3 + ix] = terrain(wx, wz);
            }
        }
        step_tank_internal(st, &mut io);
        io
    }

    #[test]
    fn flat_ground_stays_steady() {
        let mut st = make_tank(0.0, 100.0, 0.0);
        for _ in 0..40 {
            run_step(&mut st, false, |_, _| 100.0);
        }
        assert!((st.pos_y - 100.0).abs() < 0.03, "pos_y={}", st.pos_y);
        assert!(st.hull_pitch.abs() < 0.01, "pitch={}", st.hull_pitch);
        assert!(st.hull_roll.abs() < 0.01, "roll={}", st.hull_roll);
        assert!(st.grounded_fraction > 0.9);
    }

    #[test]
    fn cliff_front_overhang_does_not_sink_underground() {
        // Cliff drops from Y=100 to Y=80 at z > 2.0 (so front row lz=+2.55 hangs over cliff, CoM at z=0 is safely on cliff)
        let mut st = make_tank(0.0, 100.0, 0.0);
        for _ in 0..60 {
            run_step(&mut st, false, |_x, z| if z > 2.0 { 80.0 } else { 100.0 });
        }
        assert!(st.pos_y >= 99.85, "Tank sank underground near cliff! pos_y={}", st.pos_y);
        assert!(st.hull_pitch.to_degrees().abs() < 8.0, "Unexpected tip pitch={}deg", st.hull_pitch.to_degrees());
    }

    #[test]
    fn cliff_past_com_tips_slides_falls_and_lands_cleanly() {
        // Cliff drops from Y=100 to Y=80 at z > -0.2 (CoM at z=0 is PAST edge; only rear lz=-1.275, -2.55 rest on cliff)
        let mut st = make_tank(0.0, 100.0, 0.0);
        let mut max_nose_down = 0.0_f64;
        let mut max_impact = 0.0_f64;
        let mut saw_airborne = false;
        for _ in 0..120 {
            let io = run_step(&mut st, false, |_x, z| if z > -0.2 { 80.0 } else { 100.0 });
            if st.hull_pitch < max_nose_down {
                max_nose_down = st.hull_pitch;
            }
            if io[45] < 0.01 {
                saw_airborne = true;
            }
            if io[46] > max_impact {
                max_impact = io[46];
            }
            // Must never sink below valley floor
            assert!(st.pos_y >= 79.5, "Sank below valley floor! pos_y={}", st.pos_y);
        }
        assert!(max_nose_down < -0.25, "Did not tip nose-down over cliff! max_nose_down={}", max_nose_down);
        assert!(saw_airborne, "Never left cliff edge into freefall! pos_z={}, pos_y={}", st.pos_z, st.pos_y);
        assert!(max_impact > 0.3, "Expected landing impact after 20-block drop, got {}", max_impact);
        assert!((st.pos_y - 80.0).abs() < 0.15, "Did not settle on valley floor: pos_y={}", st.pos_y);
    }

    #[test]
    fn side_cliff_one_track_over_edge_does_not_sink() {
        // Facing +Z, right is -X. Cliff drops at x < -1.0 (right track at x=-1.45 hangs over cliff, center & left on Y=100)
        let mut st = make_tank(0.0, 100.0, 0.0);
        for _ in 0..60 {
            run_step(&mut st, false, |x, _z| if x < -1.0 { 80.0 } else { 100.0 });
        }
        assert!(st.pos_y >= 99.8, "Tank sank into side cliff! pos_y={}", st.pos_y);
    }

    #[test]
    fn side_cliff_past_com_tips_sideways_and_falls() {
        // Cliff drops at x < 0.2 (CoM at x=0 and right track at -1.45 are over abyss; only left track x=+1.45 on Y=100)
        let mut st = make_tank(0.0, 100.0, 0.0);
        let mut max_roll = 0.0_f64;
        for _ in 0..120 {
            run_step(&mut st, false, |x, _z| if x < 0.2 { 80.0 } else { 100.0 });
            if st.hull_roll > max_roll {
                max_roll = st.hull_roll;
            }
        }
        assert!(max_roll > 0.25, "Did not tip sideways over cliff! max_roll={}", max_roll);
        assert!((st.pos_y - 80.0).abs() < 0.15, "Did not fall and land on valley floor! pos_x={}, pos_y={}", st.pos_x, st.pos_y);
    }

    #[test]
    fn one_block_step_climbs_smoothly_without_launching() {
        let mut st = make_tank(0.0, 100.0, 0.0);
        let mut max_y = 100.0_f64;
        for _ in 0..45 {
            run_step(&mut st, true, |_x, z| if z > 2.0 { 101.0 } else { 100.0 });
            if st.pos_y > max_y {
                max_y = st.pos_y;
            }
        }
        assert!(st.pos_z > 5.0, "Tank failed to drive forward up step: pos_z={}", st.pos_z);
        assert!((st.pos_y - 101.0).abs() < 0.12, "Tank did not settle on upper step: pos_y={}", st.pos_y);
        assert!(max_y < 101.6, "Tank bounced too high climbing 1-block step! max_y={}", max_y);
    }

    #[test]
    fn narrow_trench_bridges_cleanly() {
        // 2-block deep trench from z=-1.0 to z=+1.0; front (+2.55) and rear (-2.55) bridge cleanly on Y=100
        let mut st = make_tank(0.0, 100.0, 0.0);
        for _ in 0..40 {
            run_step(&mut st, false, |_x, z| if z > -1.0 && z < 1.0 { 90.0 } else { 100.0 });
        }
        assert!(st.pos_y >= 99.85, "Tank fell into 2-block trench! pos_y={}", st.pos_y);
    }

    #[test]
    fn wall_nan_columns_ignored_as_floor() {
        let mut st = make_tank(0.0, 100.0, 0.0);
        for _ in 0..40 {
            run_step(&mut st, false, |x, _z| if x > 1.0 { f64::NAN } else { 100.0 });
        }
        assert!((st.pos_y - 100.0).abs() < 0.15, "pos_y={}", st.pos_y);
    }

    #[test]
    fn driving_over_cliff_at_speed_never_clips_cliff_before_edge() {
        // Cliff drops from 100 to 80 at z > 5.0; tank drives forward from z=0 at speed
        let mut st = make_tank(0.0, 100.0, 0.0);
        let mut saw_tip = false;
        for _ in 0..140 {
            run_step(&mut st, true, |_x, z| if z > 5.0 { 80.0 } else { 100.0 });
            if st.pos_z < 4.8 {
                assert!(st.pos_y >= 99.75, "Clipped into cliff before CoM passed edge! z={} y={}", st.pos_z, st.pos_y);
            }
            if st.pos_z > 5.0 && st.hull_pitch < -0.15 {
                saw_tip = true;
            }
            assert!(st.pos_y >= 79.4, "Clipped below valley floor! z={} y={}", st.pos_z, st.pos_y);
        }
        assert!(saw_tip, "Expected nose-down pitch over cliff");
        assert!(st.pos_z > 8.0, "Expected forward momentum off cliff, z={}", st.pos_z);
        assert!((st.pos_y - 80.0).abs() < 0.15, "Did not land on valley floor: y={}", st.pos_y);
    }

    #[test]
    fn staircase_descent_smooth_and_no_underground_clip() {
        // 1-block stairs descending from 100 down to 92 every 2 blocks
        let terrain = |_x: f64, z: f64| -> f64 {
            if z < 2.0 {
                100.0
            } else {
                let steps = ((z - 2.0) / 2.0).floor().min(8.0);
                100.0 - steps
            }
        };
        let mut st = make_tank(0.0, 100.0, 0.0);
        for _ in 0..90 {
            run_step(&mut st, true, terrain);
            let local_g = terrain(st.pos_x, st.pos_z);
            assert!(st.pos_y >= local_g - 0.35, "Sank into stairs! z={} y={} g={}", st.pos_z, st.pos_y, local_g);
        }
        assert!(st.pos_z > 18.0, "Stuck on stairs at z={}", st.pos_z);
        assert!((st.pos_y - 92.0).abs() < 0.25, "Did not reach bottom of stairs: y={}", st.pos_y);
    }
}
