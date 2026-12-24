import Foundation
import PhotosUI
import SwiftUI
import UIKit

private struct CropImageItem: Identifiable {
    let id = UUID()
    let image: UIImage
}

struct OnboardingView: View {
    @ObservedObject var viewModel: AppViewModel
    let isEditing: Bool

    @State private var displayName: String = ""
    @State private var selectedEmoji: String = PayloadValidator.defaultEmoji
    @State private var selectedVehicle: String = PayloadValidator.defaultVehiclePref
    @State private var photoData: String = ""
    @State private var previewImage: UIImage? = nil
    @State private var searchQuery: String = ""
    @State private var selectedCategory: String = "All"
    @State private var selectedPhotoItem: PhotosPickerItem? = nil
    @State private var cropSourceItem: CropImageItem? = nil
    @State private var isProcessingPhoto: Bool = false
    @State private var localError: String? = nil
    @State private var didLoadInitial: Bool = false
    @FocusState private var focusedField: Field?

    private let allEmojis: [EmojiEntry] = EmojiCatalog.load()
    private let gridColumns = Array(repeating: GridItem(.flexible(), spacing: 6), count: 7)

    private enum Field: Hashable {
        case name
        case emojiSearch
    }

    private var filteredEmojis: [EmojiEntry] {
        EmojiCatalog.filter(allEmojis, category: selectedCategory, query: searchQuery)
    }

    var body: some View {
        ZStack {
            AppTheme.backgroundGradient
                .ignoresSafeArea()

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: 18) {
                    headerSection
                    avatarSection
                    nameSection
                    vehicleSection
                    emojiPickerSection

                    if let message = localError ?? viewModel.errorMessage, !message.isEmpty {
                        errorBanner(message)
                    }

                    actionButtons
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 24)
                .frame(maxWidth: 460)
                .frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)

            if let item = cropSourceItem {
                ZStack {
                    Color.black.opacity(0.72)
                        .ignoresSafeArea()

                    AvatarCropSheet(
                        source: item.image,
                        onCancel: {
                            cropSourceItem = nil
                        },
                        onConfirm: { rotationDeg, zoom, offsetXNorm, offsetYNorm in
                            cropSourceItem = nil
                            encodeCroppedPhoto(
                                source: item.image,
                                rotationDeg: rotationDeg,
                                zoom: zoom,
                                offsetXNorm: offsetXNorm,
                                offsetYNorm: offsetYNorm
                            )
                        }
                    )
                }
                .transition(.opacity)
                .zIndex(10)
            }
        }
        .animation(.easeInOut(duration: 0.18), value: cropSourceItem?.id)
        .toolbar {
            ToolbarItemGroup(placement: .keyboard) {
                Spacer()
                Button("Done") {
                    focusedField = nil
                }
            }
        }
        .onAppear {
            guard !didLoadInitial else { return }
            didLoadInitial = true
            if let existing = viewModel.profile {
                displayName = existing.displayName
                selectedEmoji = existing.emoji.isEmpty ? PayloadValidator.defaultEmoji : existing.emoji
                selectedVehicle = existing.vehiclePref.isEmpty ? PayloadValidator.defaultVehiclePref : existing.vehiclePref
                photoData = existing.photoData
                previewImage = existing.photoData.isEmpty ? nil : AvatarPhotoEncoder.decodeDataURL(existing.photoData)
            }
        }
        .onChange(of: selectedPhotoItem) { newItem in
            guard let newItem else { return }
            loadPickedPhoto(newItem)
        }
        .onChange(of: displayName) { nextValue in
            let clamped = PayloadValidator.truncateUTF16(nextValue, maxUTF16Length: PayloadValidator.maxDisplayNameLength)
            if clamped != nextValue {
                displayName = clamped
            }
            if localError != nil {
                localError = nil
            }
        }
    }

    private var headerSection: some View {
        VStack(spacing: 6) {
            Text(isEditing ? "Edit Profile" : "Set Up Friend Globe")
                .font(.title2.weight(.bold))
                .foregroundColor(AppTheme.textPrimary)

            Text(isEditing
                 ? "Update your map pin name, photo, emoji, or default vehicle."
                 : "Pick your map pin look and start sharing your live location with your TV.")
                .font(.subheadline)
                .foregroundColor(AppTheme.textMuted)
                .multilineTextAlignment(.center)
        }
    }

    private var avatarSection: some View {
        VStack(spacing: 12) {
            ZStack {
                Circle()
                    .fill(AppTheme.avatarBg)
                    .frame(width: 92, height: 92)

                if let image = previewImage {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: 88, height: 88)
                        .clipShape(Circle())
                } else {
                    Text(selectedEmoji)
                        .font(.system(size: 46))
                }

                if isProcessingPhoto {
                    Circle()
                        .fill(Color.black.opacity(0.5))
                        .frame(width: 92, height: 92)
                    ProgressView()
                        .tint(AppTheme.snapYellow)
                }
            }
            .overlay(
                Circle()
                    .stroke(AppTheme.snapYellow, lineWidth: 2.5)
            )

            HStack(spacing: 10) {
                PhotosPicker(selection: $selectedPhotoItem, matching: .images) {
                    HStack(spacing: 6) {
                        Image(systemName: "photo.fill")
                            .font(.footnote.weight(.semibold))
                        Text(photoData.isEmpty ? "Add Face Photo" : "Change Photo")
                            .font(.subheadline.weight(.semibold))
                    }
                    .foregroundColor(AppTheme.onSecondary)
                    .padding(.horizontal, 14)
                    .frame(height: 38)
                    .background(AppTheme.orbitBlue)
                    .clipShape(Capsule())
                }
                .disabled(isProcessingPhoto)

                if !photoData.isEmpty {
                    Button {
                        photoData = ""
                        previewImage = nil
                        localError = nil
                    } label: {
                        Text("Use Emoji")
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(AppTheme.textPrimary)
                            .padding(.horizontal, 14)
                            .frame(height: 38)
                            .background(AppTheme.surfaceVariant)
                            .overlay(
                                Capsule()
                                    .stroke(AppTheme.cardStroke, lineWidth: 1)
                            )
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .disabled(isProcessingPhoto)
                }
            }
        }
    }

    private var nameSection: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Display Name")
                .font(.caption.weight(.semibold))
                .foregroundColor(AppTheme.textMuted)

            TextField("Your name on TV map", text: $displayName)
                .font(.body.weight(.medium))
                .foregroundColor(AppTheme.textPrimary)
                .textInputAutocapitalization(.words)
                .submitLabel(.done)
                .focused($focusedField, equals: .name)
                .onSubmit {
                    focusedField = nil
                }
                .padding(.horizontal, 14)
                .frame(height: 48)
                .background(AppTheme.cardSurface)
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(AppTheme.cardStroke, lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
    }

    private var vehicleSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Default Vehicle")
                .font(.caption.weight(.semibold))
                .foregroundColor(AppTheme.textMuted)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(VehicleOption.allCases) { option in
                        let isSelected = selectedVehicle == option.rawValue
                        Button {
                            selectedVehicle = option.rawValue
                        } label: {
                            Text(option.label)
                                .font(.subheadline.weight(.semibold))
                                .foregroundColor(isSelected ? AppTheme.onPrimary : AppTheme.textPrimary)
                                .padding(.horizontal, 14)
                                .frame(height: 36)
                                .background(isSelected ? AppTheme.snapYellow : AppTheme.surfaceVariant)
                                .overlay(
                                    Capsule()
                                        .stroke(isSelected ? AppTheme.snapYellow : AppTheme.cardStroke, lineWidth: 1)
                                )
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private var emojiPickerSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Emoji Face")
                .font(.caption.weight(.semibold))
                .foregroundColor(AppTheme.textMuted)

            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .font(.footnote)
                    .foregroundColor(AppTheme.textMuted)

                TextField("Search \(allEmojis.count) emoji faces…", text: $searchQuery)
                    .font(.subheadline)
                    .foregroundColor(AppTheme.textPrimary)
                    .autocorrectionDisabled(true)
                    .textInputAutocapitalization(.never)
                    .submitLabel(.search)
                    .focused($focusedField, equals: .emojiSearch)
                    .onSubmit {
                        focusedField = nil
                    }

                if !searchQuery.isEmpty {
                    Button {
                        searchQuery = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.footnote)
                            .foregroundColor(AppTheme.textMuted)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Clear emoji search")
                }
            }
            .padding(.horizontal, 12)
            .frame(height: 40)
            .background(AppTheme.cardSurface)
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(AppTheme.cardStroke, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(EmojiCatalog.categories, id: \.self) { category in
                        let isSelected = selectedCategory == category
                        Button {
                            selectedCategory = category
                        } label: {
                            Text(category)
                                .font(.caption.weight(.semibold))
                                .foregroundColor(isSelected ? AppTheme.onSecondary : AppTheme.textMuted)
                                .padding(.horizontal, 12)
                                .frame(height: 30)
                                .background(isSelected ? AppTheme.orbitBlue : AppTheme.surfaceVariant)
                                .overlay(
                                    Capsule()
                                        .stroke(isSelected ? AppTheme.orbitBlue : AppTheme.cardStroke, lineWidth: 1)
                                )
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            let results = filteredEmojis
            ScrollView(.vertical, showsIndicators: true) {
                if results.isEmpty {
                    Text("No emojis match \"\(searchQuery)\"")
                        .font(.footnote)
                        .foregroundColor(AppTheme.textMuted)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 24)
                } else {
                    LazyVGrid(columns: gridColumns, spacing: 6) {
                        ForEach(results) { entry in
                            let isSelected = selectedEmoji == entry.glyph
                            Button {
                                selectedEmoji = entry.glyph
                            } label: {
                                Text(entry.glyph)
                                    .font(.system(size: 24))
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 40)
                                    .background(isSelected ? AppTheme.snapYellow.opacity(0.2) : Color.clear)
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                            .stroke(isSelected ? AppTheme.snapYellow : Color.clear, lineWidth: 1.5)
                                    )
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(entry.name.isEmpty ? entry.glyph : entry.name)
                        }
                    }
                    .padding(8)
                }
            }
            .frame(height: 220)
            .background(AppTheme.emojiBoxBg)
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(AppTheme.cardStroke, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
    }

    private func errorBanner(_ message: String) -> some View {
        Text(message)
            .font(.footnote.weight(.medium))
            .foregroundColor(AppTheme.errorCoral)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity)
            .background(AppTheme.errorSurface)
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(AppTheme.errorBorder, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private var actionButtons: some View {
        VStack(spacing: 10) {
            Button {
                submitProfile()
            } label: {
                HStack(spacing: 8) {
                    if viewModel.isSavingProfile {
                        ProgressView()
                            .tint(AppTheme.onPrimary)
                    }
                    Text(isEditing ? "Save Changes" : "Save & Start Sharing")
                        .font(.headline.weight(.bold))
                        .foregroundColor(AppTheme.onPrimary)
                }
                .frame(maxWidth: .infinity)
                .frame(height: 54)
                .background(AppTheme.snapYellow)
                .clipShape(Capsule())
            }
            .buttonStyle(.plain)
            .disabled(viewModel.isSavingProfile || isProcessingPhoto)
            .opacity((viewModel.isSavingProfile || isProcessingPhoto) ? 0.65 : 1)

            if isEditing {
                Button("Cancel") {
                    focusedField = nil
                    viewModel.errorMessage = nil
                    viewModel.editingProfile = false
                }
                .font(.subheadline.weight(.semibold))
                .foregroundColor(AppTheme.textMuted)
                .frame(height: 40)
            }
        }
        .padding(.top, 4)
    }

    private func submitProfile() {
        focusedField = nil
        let trimmed = displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            localError = "Please enter your name"
            return
        }
        localError = nil
        viewModel.saveProfile(
            displayName: trimmed,
            emoji: selectedEmoji,
            vehiclePref: selectedVehicle,
            photoData: photoData,
            autoStartSharing: true
        )
    }

    private func loadPickedPhoto(_ item: PhotosPickerItem) {
        selectedPhotoItem = nil
        isProcessingPhoto = true
        localError = nil

        Task {
            let loadedData = try? await item.loadTransferable(type: Data.self)
            guard let loadedData, !loadedData.isEmpty else {
                isProcessingPhoto = false
                localError = "Could not load that image. Please try another photo."
                return
            }

            let normalized = await Task.detached(priority: .userInitiated) {
                AvatarPhotoEncoder.loadNormalizedImage(from: loadedData)
            }.value

            isProcessingPhoto = false
            guard let normalized else {
                localError = "Could not decode that image format. Please choose a JPEG, PNG, or HEIC photo."
                return
            }
            cropSourceItem = CropImageItem(image: normalized)
        }
    }

    private func encodeCroppedPhoto(
        source: UIImage,
        rotationDeg: CGFloat,
        zoom: CGFloat,
        offsetXNorm: CGFloat,
        offsetYNorm: CGFloat
    ) {
        isProcessingPhoto = true
        localError = nil

        Task {
            let encoded = await Task.detached(priority: .userInitiated) {
                AvatarPhotoEncoder.cropAndEncode(
                    image: source,
                    rotationDeg: rotationDeg,
                    zoom: zoom,
                    offsetXNorm: offsetXNorm,
                    offsetYNorm: offsetYNorm
                )
            }.value

            isProcessingPhoto = false
            guard let encoded else {
                localError = "Could not fit photo under Firebase size limits. Try zooming in or another photo."
                return
            }
            photoData = encoded
            previewImage = AvatarPhotoEncoder.decodeDataURL(encoded)
        }
    }
}
