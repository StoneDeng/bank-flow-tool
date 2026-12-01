package com.bankflow.model;

/**
 * 车辆信息模型
 */
public class VehicleRecord {
    private String ownerName;         // 机动车所有人
    private String ownerIdCard;       // 身份证号
    private String plateNumber;       // 号牌号码
    private String plateType;         // 号牌种类
    private String brand;             // 中文品牌
    private String color;             // 车身颜色
    private String registerDate;      // 初次登记日期
    private String status;            // 机动车状态
    private String mortgaged;         // 是否抵押/质押
    private String energyType;        // 能源种类
    private String displacement;      // 排量
    private String address;           // 住所地址
    private String temporaryAddress;  // 暂住地址
    private String vin;               // 车辆识别代码

    public String getOwnerName() { return ownerName; }
    public void setOwnerName(String ownerName) { this.ownerName = ownerName; }
    public String getOwnerIdCard() { return ownerIdCard; }
    public void setOwnerIdCard(String ownerIdCard) { this.ownerIdCard = ownerIdCard; }
    public String getPlateNumber() { return plateNumber; }
    public void setPlateNumber(String plateNumber) { this.plateNumber = plateNumber; }
    public String getPlateType() { return plateType; }
    public void setPlateType(String plateType) { this.plateType = plateType; }
    public String getBrand() { return brand; }
    public void setBrand(String brand) { this.brand = brand; }
    public String getColor() { return color; }
    public void setColor(String color) { this.color = color; }
    public String getRegisterDate() { return registerDate; }
    public void setRegisterDate(String registerDate) { this.registerDate = registerDate; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getMortgaged() { return mortgaged; }
    public void setMortgaged(String mortgaged) { this.mortgaged = mortgaged; }
    public String getEnergyType() { return energyType; }
    public void setEnergyType(String energyType) { this.energyType = energyType; }
    public String getDisplacement() { return displacement; }
    public void setDisplacement(String displacement) { this.displacement = displacement; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getTemporaryAddress() { return temporaryAddress; }
    public void setTemporaryAddress(String temporaryAddress) { this.temporaryAddress = temporaryAddress; }
    public String getVin() { return vin; }
    public void setVin(String vin) { this.vin = vin; }

    public String ownerKey() {
        return normalize(ownerName);
    }

    public String unitKey() {
        String chassis = normalize(vin);
        if (!chassis.isEmpty()) return chassis;
        String plate = normalize(plateNumber);
        if (!plate.isEmpty()) return plate;
        return "row#" + Integer.toHexString(System.identityHashCode(this));
    }

    public String dedupKey() {
        return ownerKey() + "#" + unitKey();
    }

    public boolean hasDedupKey() {
        return !normalize(vin).isEmpty() || !normalize(plateNumber).isEmpty();
    }

    private static String normalize(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").trim();
    }
}
