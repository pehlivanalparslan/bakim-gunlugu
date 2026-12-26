import Foundation
#if !canImport(Darwin)
import CZlib
#endif

/// Başlıksız deflate verisini açar; bozuksa nil. Linux yolu yalnız testler içindir.
func inflated(_ packed: Data) -> Data? {
    #if canImport(Darwin)
    return try? (packed as NSData).decompressed(using: .zlib) as Data
    #else
    var stream = z_stream()
    guard inflateInit2_(&stream, -MAX_WBITS, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size)) == Z_OK else { return nil }
    defer { inflateEnd(&stream) }
    var input = [UInt8](packed), plain = Data(), status = Z_OK
    input.withUnsafeMutableBufferPointer { source in
        stream.next_in = source.baseAddress
        stream.avail_in = UInt32(source.count)
        var chunk = [UInt8](repeating: 0, count: 65_536)
        while status == Z_OK {
            let written = chunk.withUnsafeMutableBufferPointer { target in
                stream.next_out = target.baseAddress
                stream.avail_out = UInt32(target.count)
                status = inflate(&stream, Z_NO_FLUSH)
                return target.count - Int(stream.avail_out)
            }
            plain.append(contentsOf: chunk.prefix(written))
        }
    }
    return status == Z_STREAM_END ? plain : nil
    #endif
}
