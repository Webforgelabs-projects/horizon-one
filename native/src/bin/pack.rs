use std::{env, fs};
fn main() {
    for (i, name) in env::args().skip(1).enumerate() {
        let data = adblock_ffi::compile(&fs::read_to_string(&name).unwrap(), i == 0)
            .expect("Invalid list");
        println!("{} {}", name, data.len());
        fs::write(format!("{}.idx", name), data).unwrap();
    }
}
