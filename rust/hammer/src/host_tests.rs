//! What crosses into Hammer, through an in-memory Extism kernel and a fake `hammer_dispatch`.

use serde_json::{Value, json};

/// Stands in for Extism's kernel memory and Hammer's dispatch, one per test thread.
pub mod kernel {
    use std::cell::RefCell;
    use std::collections::BTreeMap;

    type Host = Box<dyn FnMut(&[u8]) -> Vec<u8>>;

    #[derive(Default)]
    struct Kernel {
        memory: Vec<u8>,
        // Each live allocation's offset and length.
        blocks: BTreeMap<u64, u64>,
        host: Option<Host>,
    }

    thread_local! {
        static KERNEL: RefCell<Kernel> = RefCell::default();
    }

    /// Answers each dispatch on this thread with `host`, given the request message.
    pub fn serve(host: impl FnMut(&[u8]) -> Vec<u8> + 'static) {
        KERNEL.with_borrow_mut(|kernel| kernel.host = Some(Box::new(host)));
    }

    /// How many allocations have not been freed.
    pub fn live() -> usize {
        KERNEL.with_borrow(|kernel| kernel.blocks.len())
    }

    /// Bytes put into the kernel as Hammer would, for reading back with the kit's own readers.
    pub fn put(bytes: &[u8]) -> u64 {
        let offset = unsafe { alloc(bytes.len() as u64) };
        KERNEL.with_borrow_mut(|kernel| kernel.memory[offset as usize..][..bytes.len()].copy_from_slice(bytes));
        offset
    }

    pub unsafe fn alloc(length: u64) -> u64 {
        KERNEL.with_borrow_mut(|kernel| {
            // Offset 0 is never handed out.
            let offset = kernel.memory.len().max(1) as u64;
            kernel.memory.resize((offset + length) as usize, 0xAA);
            kernel.blocks.insert(offset, length);
            offset
        })
    }

    pub unsafe fn free(offset: u64) {
        KERNEL.with_borrow_mut(|kernel| assert!(kernel.blocks.remove(&offset).is_some(), "freed {offset} twice"));
    }

    pub unsafe fn length(offset: u64) -> u64 {
        KERNEL.with_borrow(|kernel| kernel.blocks[&offset])
    }

    pub unsafe fn load_u8(offset: u64) -> u8 {
        KERNEL.with_borrow(|kernel| kernel.memory[offset as usize])
    }

    pub unsafe fn load_u64(offset: u64) -> u64 {
        KERNEL.with_borrow(|kernel| u64::from_le_bytes(kernel.memory[offset as usize..][..8].try_into().unwrap()))
    }

    pub unsafe fn store_u8(offset: u64, value: u8) {
        KERNEL.with_borrow_mut(|kernel| kernel.memory[offset as usize] = value);
    }

    pub unsafe fn store_u64(offset: u64, value: u64) {
        KERNEL.with_borrow_mut(|kernel| kernel.memory[offset as usize..][..8].copy_from_slice(&value.to_le_bytes()));
    }

    pub unsafe fn hammer_dispatch(request: u64) -> u64 {
        let message = KERNEL.with_borrow(|kernel| {
            let length = kernel.blocks[&request] as usize;
            kernel.memory[request as usize..][..length].to_vec()
        });
        let mut host = KERNEL.with_borrow_mut(|kernel| kernel.host.take()).expect("no host is serving");
        let reply = host(&message);
        KERNEL.with_borrow_mut(|kernel| kernel.host = Some(host));
        put(&reply)
    }
}

/// A dispatch message: `json`, then a 0x00 and `body` when there is one.
pub fn message(json: &Value, body: Option<&[u8]>) -> Vec<u8> {
    let mut message = serde_json::to_vec(json).unwrap();
    if let Some(body) = body {
        message.push(0);
        message.extend_from_slice(body);
    }
    message
}

/// A request message as its JSON and its body.
pub fn request_parts(message: &[u8]) -> (Value, Option<Vec<u8>>) {
    match message.iter().position(|&byte| byte == 0) {
        Some(zero) => (serde_json::from_slice(&message[..zero]).unwrap(), Some(message[zero + 1..].to_vec())),
        None => (serde_json::from_slice(message).unwrap(), None),
    }
}

/// Bytes with a 0x00 among them and a length that is not a multiple of 8.
fn bytes(length: usize) -> Vec<u8> {
    (0..length).map(|i| (i * 7 % 256) as u8).collect()
}

#[test]
fn a_message_splits_at_its_first_zero() {
    for json_length in 0..20 {
        for body_length in [0, 1, 7, 8, 9, 23] {
            let mut sent = vec![b'x'; json_length];
            sent.push(0);
            sent.extend(bytes(body_length));
            let offset = kernel::put(&sent);
            let (json, body) = crate::message_from_kernel(offset);
            unsafe { kernel::free(offset) };
            assert_eq!(json, vec![b'x'; json_length]);
            assert_eq!(body, Some(bytes(body_length)), "{json_length} {body_length}");
        }
        let offset = kernel::put(&vec![b'x'; json_length]);
        assert_eq!(crate::message_from_kernel(offset), (vec![b'x'; json_length], None));
        unsafe { kernel::free(offset) };
    }
    assert_eq!(kernel::live(), 0);
}

#[test]
fn parts_join_into_one_allocation() {
    for (a, b) in [(0, 0), (1, 9), (7, 8), (13, 3)] {
        let parts = [bytes(a), vec![0], bytes(b)];
        let offset = crate::to_kernel_parts(&[&parts[0], &parts[1], &parts[2]]);
        assert_eq!(crate::from_kernel(offset), parts.concat());
        unsafe { kernel::free(offset) };
    }
    assert_eq!(kernel::live(), 0);
}

#[test]
fn call_bytes_returns_the_reply_body() {
    let content = bytes(21);
    let sent = content.clone();
    kernel::serve(move |request| {
        let (json, body) = request_parts(request);
        assert_eq!(json, json!({"operation": "image.bytes", "input": {"project": "Storm", "id": 3}}));
        assert_eq!(body, None);
        message(&json!({"output": {}}), Some(&sent))
    });
    assert_eq!(crate::call_bytes("image.bytes", &json!({"project": "Storm", "id": 3})).unwrap(), content);
    assert_eq!(kernel::live(), 0);

    kernel::serve(|_| message(&json!({"output": {}}), Some(&[])));
    assert_eq!(crate::call_bytes("image.bytes", &json!({})).unwrap(), Vec::<u8>::new());
}

#[test]
fn call_bytes_reports_errors_and_a_missing_body() {
    kernel::serve(|_| message(&json!({"error": {"kind": "NotFound", "message": "No image 3"}}), None));
    let error = crate::call_bytes("image.bytes", &json!({"project": "Storm", "id": 3})).unwrap_err();
    assert_eq!(error.to_string(), "NotFound: No image 3");

    kernel::serve(|_| message(&json!({"output": {}}), None));
    let error = crate::call_bytes("image.bytes", &json!({})).unwrap_err();
    assert_eq!(error.to_string(), "Failed: Hammer sent no bytes for image.bytes");
    assert_eq!(kernel::live(), 0);
}

#[test]
fn call_with_bytes_sends_them_after_the_request() {
    let content = bytes(17);
    let sent = content.clone();
    kernel::serve(move |request| {
        let (json, body) = request_parts(request);
        assert_eq!(
            json,
            json!({"operation": "image.add.bytes", "input": {"project": "Storm", "name": "Map", "extension": "png"}})
        );
        assert_eq!(body.as_deref(), Some(&sent[..]));
        message(&json!({"output": {"id": 9, "name": "Map", "extension": "png", "inUse": false}}), None)
    });
    let summary: crate::ops::ImageSummary = crate::call_with_bytes(
        "image.add.bytes",
        &json!({"project": "Storm", "name": "Map", "extension": "png"}),
        &content,
    )
    .unwrap();
    assert_eq!((summary.id, summary.in_use), (9, false));

    kernel::serve(|request| {
        assert_eq!(request_parts(request).1, Some(Vec::new()));
        message(&json!({"error": {"kind": "InvalidInput", "message": "Not a PNG"}}), None)
    });
    let error = crate::call_with_bytes::<Value>("image.add.bytes", &json!({}), &[]).unwrap_err();
    assert_eq!(error.to_string(), "InvalidInput: Not a PNG");
    assert_eq!(kernel::live(), 0);
}

#[test]
fn call_sends_no_body() {
    kernel::serve(|request| {
        assert!(!request.contains(&0));
        message(&json!({"output": [1, 2]}), None)
    });
    assert_eq!(crate::call::<Vec<i32>>("scene.tree", &json!({"project": "Storm"})).unwrap(), vec![1, 2]);
    assert_eq!(kernel::live(), 0);
}
