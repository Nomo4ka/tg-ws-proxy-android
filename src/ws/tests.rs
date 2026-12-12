use super::*;
use crate::crypto::TrackedStream;
use crate::proxy::bridge_ws;
use tokio::net::TcpListener;
use tokio::sync::Mutex;
use tokio_util::sync::CancellationToken;

#[tokio::test]
async fn frame_length_boundaries_roundtrip() {
    for len in [0, 1, 125, 126, 255, 65535, 65536, 65537] {
        for masked in [false, true] {
            let data: Vec<u8> = (0..len).map(|i| (i % 251) as u8).collect();
            let wire = build_frame(OP_BINARY, &data, masked);
            let mut reader = BufReader::with_capacity(19, wire.as_slice());
            assert_eq!(read_frame_generic(&mut reader).await.unwrap(),
                       (OP_BINARY, data, true));
        }
    }
}

#[tokio::test]
async fn oversized_and_incomplete_frames_do_not_succeed() {
    let mut header = vec![0x82, 127];
    header.extend_from_slice(&(MAX_FRAME_PAYLOAD + 1).to_be_bytes());
    let error = read_frame_generic(&mut BufReader::new(header.as_slice())).await.unwrap_err();
    assert!(matches!(error, WsError::Other(text) if text.contains("too large")));
    let truncated = [0x82, 5, 1, 2];
    let error = read_frame_generic(&mut BufReader::new(&truncated[..])).await.unwrap_err();
    assert!(matches!(error, WsError::Io(e) if e.kind() == std::io::ErrorKind::UnexpectedEof));
}

#[tokio::test]
async fn keepalive_between_fragments_preserves_message() {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let mut peer = TcpStream::connect(listener.local_addr().unwrap()).await.unwrap();
    let (socket, _) = listener.accept().await.unwrap();
    let (read, write) = tokio::io::split(socket);
    let ws = RawWebSocket {
        reader: Mutex::new(WsReader::Plain(BufReader::new(read))),
        writer: Mutex::new(WsWriter::Plain(write)),
        frag: Mutex::new(Vec::new()),
        closed: AtomicBool::new(false),
        secure: false,
    };
    let mut first = build_frame(OP_BINARY, b"ab", false);
    first[0] &= 0x7f;
    peer.write_all(&first).await.unwrap();
    peer.write_all(&build_frame(OP_PING, b"pulse", false)).await.unwrap();
    peer.write_all(&build_frame(OP_CONT, b"cd", false)).await.unwrap();
    let limit = Duration::from_secs(3);
    assert_eq!(ws.recv_with_timeout(limit).await.unwrap(), b"abcd");
    let mut reader = BufReader::new(peer);
    let pong = tokio::time::timeout(limit, read_frame_generic(&mut reader)).await.unwrap().unwrap();
    assert_eq!(pong, (OP_PONG, b"pulse".to_vec(), true));
}

#[tokio::test]
async fn bridge_moves_data_both_ways_and_stops_while_idle() {
    tokio::time::timeout(Duration::from_secs(5), async {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let peer = TcpStream::connect(listener.local_addr().unwrap()).await.unwrap();
        let (socket, _) = listener.accept().await.unwrap();
        let (read, write) = tokio::io::split(socket);
        let ws = RawWebSocket {
            reader: Mutex::new(WsReader::Plain(BufReader::new(read))),
            writer: Mutex::new(WsWriter::Plain(write)),
            frag: Mutex::new(Vec::new()),
            closed: AtomicBool::new(false),
            secure: false,
        };
        let (mut client, local) = tokio::io::duplex(8192);
        let (rx, tx) = tokio::io::split(local);
        let cancel = CancellationToken::new();
        // Matching test streams cancel each other so payloads can be compared directly.
        let stream = || TrackedStream::new(&[1; 32], &[2; 16]);
        let bridge = tokio::spawn(bridge_ws(
            rx, tx, ws, "test".into(), 1, false, None,
            stream(), stream(), stream(), stream(), cancel.clone(),
        ));
        let mut peer = BufReader::new(peer);
        for size in [1, 125, 126, 4096] {
            let payload = vec![0x42; size];
            client.write_all(&payload).await.unwrap();
            let (opcode, data, fin) = read_frame_generic(&mut peer).await.unwrap();
            assert!(fin && opcode == OP_BINARY);
            assert_eq!(data, payload);
            peer.write_all(&build_frame(OP_BINARY, &payload, false)).await.unwrap();
            let mut received = vec![0; size];
            client.read_exact(&mut received).await.unwrap();
            assert_eq!(received, payload);
        }
        cancel.cancel();
        bridge.await.unwrap();
        assert_eq!(client.read(&mut [0]).await.unwrap(), 0);
    }).await.expect("bridge timed out");
}
