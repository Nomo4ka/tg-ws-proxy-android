use super::*;
use crate::crypto::TrackedStream;
use crate::proxy::bridge_ws;
use tokio::net::TcpListener;
use tokio::sync::Mutex;
use tokio_util::sync::CancellationToken;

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
