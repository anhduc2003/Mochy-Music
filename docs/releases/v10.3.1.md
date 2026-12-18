# Mochy 10.3.1 — đồng bộ với upstream (build#1324)

Bản này kéo repo lên ngang upstream `realidkroo/Mochy-Music` 10.3.1, sau khi dừng ở 8.5.2. Đây là
lần đồng bộ lớn nhất từ trước tới giờ: 311 commit upstream, 1791 file thay đổi.

## Upstream mang về gì

- **Module dạng gói (.mochypck)**: module giờ có thể là một gói nhị phân chạy trong sandbox riêng,
  có chữ ký, thay vì chỉ zip mang code. Có thêm Spotify, Navidrome, Apple Music dạng gói rời.
- **InnerTubeX**: phần lấy luồng phát YouTube chuyển sang thư viện `innertubex`, bỏ nhánh
  `providers/innertube` cũ. Nhờ vậy bản build nhẹ hơn và theo kịp các thay đổi của YouTube.
- **Khung ứng dụng mới**: màn hình chính, trình phát và bảng dưới được dựng lại, bảng màu và
  đường đọc cơ sở dữ liệu thống nhất về một mối, mở trình phát nhanh hơn.
- **Trình phát**: cover morph, chuyển FLAC mượt, lyric theo từng từ, hiệu ứng âm thanh (reverb,
  crossmix), mix 2gether đồng bộ khi bỏ qua bài.
- **Nhập/xuất dữ liệu**: có thêm sao lưu Google Drive, và bộ nhập theo tài khoản.
- **Cập nhật ứng dụng**: bộ cài đặt mới kiểm tra chữ ký trước khi mở trình cài.

## Phần của fork vẫn giữ

- **Tiếng Việt**: toàn bộ chuỗi của bản 8.5.2 vẫn còn, cộng thêm chuỗi mới của 10.3.1 đã có bản dịch
  từ upstream ở những chỗ upstream đã dịch.
- **SoundCloud**: module `:modules:soundcloud` chạy tiếp trên API module mới, kèm trang SoundCloud,
  đăng nhập bằng cookie và bình luận.
- **Cửa hàng module của fork**: vẫn đọc `modules/catalog.json` trước, nên thẻ Module Store trong Cài
  đặt vẫn mở được dù fork không có khoá chính thức.
- **Feed Việt Nam**: Home vẫn ưu tiên ngôn ngữ đang hiển thị khi chọn vùng nội dung, và vẫn xếp các
  kệ nhạc Việt lên trước khi chạy ở vùng VN.
- **Nền ứng dụng tuỳ chỉnh**: ảnh nền, gradient và độ mờ của fork vẫn dùng được.
- **Ký bằng một khoá duy nhất**: bản cài vẫn đè lên bản cũ và giữ thư viện.

## Những chỗ phải chọn tay khi gộp

- **Khoá ký**: giữ `keystore/persistent-debug.keystore` của fork (CI giải mã `MOCHY_KEYSTORE_B64`),
  đồng thời nhận thêm cờ `STORE_GUARD_SIGNED` của upstream cho bản release.
- **Phiên bản**: `versionName` theo upstream (`10.3.1 build#1324`), `versionCode` giữ kiểu đếm của
  fork và tăng lên `100` để bản mới cài đè được bản 8.5.2 đang có trên máy.
- **CI phát hành**: bỏ `release.yml` mới của upstream, giữ `release-apk.yml` của fork (ghi chú phát
  hành tiếng Việt, ký bằng khoá cố định). Hai workflow cùng chạy khi đẩy tag sẽ tạo hai bản phát hành.
- **`providers/innertube`, `kugou`, `lrclib`**: upstream xoá hẳn; bản fork từng vá thêm timeout HTTP
  cho KuGou/LrcLib và retry 429 cho InnerTube. Phần đó giờ nằm trong thư viện/gói của upstream nên
  không mang sang được.
- **Mục SoundCloud trên Home**: chưa gắn lại vào bố cục Home mới; trang SoundCloud vẫn mở được từ
  Explore và từ trang module.
- **Kiểu Home "Editorial" của fork**: tạm dùng bố cục HOP_IN cho tới khi dựng lại theo khung mới.

## Đã kiểm tra

- `./gradlew :app:compileArm64FossDebugKotlin` — biên dịch qua.
- `./gradlew :desktop:compileKotlin` — biên dịch qua.
- `./gradlew :modules:soundcloud:test :modules:api:test` — test qua.

Chưa cài lên điện thoại thật; bản APK đầu tiên cần được thử tay trước khi phát hành.
